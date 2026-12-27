#!/usr/bin/env node
//
// override-check-npm.mjs — the npm half of scripts/override-check.sh: is each `overrides` entry still needed?
//
// Usage: scripts/override-check-npm.mjs <app directory>...
//
// Reads the app's package.json and package-lock.json, no install. A lock entry keeps the range its own package
// declares, before the override applies. An override is needed while one dependent's range admits a version below
// the override's floor, `semver.minVersion` of each. `semver` comes from events-frontend/node_modules.
// Reaches no network and writes nothing. Exit 0 when none is removable, 1 when one is, 2 when a file is missing.

import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const HELP = 'Usage: scripts/override-check-npm.mjs <app directory>...'
const REPO = join(dirname(fileURLToPath(import.meta.url)), '..')
const FIELDS = ['dependencies', 'optionalDependencies', 'peerDependencies']

// One result per override: { name, status: 'needed' | 'removable' | 'unchecked', detail }.
export function checkOverrides(pkg, lock, semver) {
  const results = []
  for (const [name, spec] of Object.entries(pkg.overrides ?? {})) {
    if (typeof spec !== 'string' || !semver.validRange(spec)) {
      results.push({ name, status: 'unchecked', detail: `the override is ${JSON.stringify(spec)}, not a version range` })
      continue
    }
    const floor = semver.minVersion(spec).version
    const asks = []
    for (const [path, entry] of Object.entries(lock.packages ?? {})) {
      if (path === '') continue
      for (const field of FIELDS) {
        const range = entry[field]?.[name]
        if (range === undefined) continue
        const dependent = path.replace(/^.*node_modules\//, '')
        if (!semver.validRange(range)) {
          asks.push({ dependent, range, min: null })
          continue
        }
        asks.push({ dependent, range, min: semver.minVersion(range).version })
      }
    }
    const below = asks.filter((ask) => ask.min === null || semver.lt(ask.min, floor))
    if (below.length > 0) {
      const lowest = below.reduce((a, b) => (a.min === null || (b.min !== null && semver.lt(b.min, a.min)) ? b : a))
      const more = below.length > 1 ? `, and ${below.length - 1} more dependent(s)` : ''
      results.push({ name, status: 'needed', detail: `${lowest.range} -> ${spec}, asked by ${lowest.dependent}${more}` })
    } else if (asks.length === 0) {
      results.push({ name, status: 'removable', detail: 'no package in the lockfile depends on it' })
    } else {
      results.push({ name, status: 'removable', detail: `every dependent's range starts at or above ${floor}` })
    }
  }
  return results
}

function main(dirs) {
  const require = createRequire(join(REPO, 'events-frontend', 'package.json'))
  let semver
  try {
    semver = require('semver')
  } catch {
    console.error('override-check-npm: semver is not installed; run npm ci in events-frontend/')
    process.exit(2)
  }
  let removable = false
  for (const dir of dirs) {
    let pkg, lock
    try {
      pkg = JSON.parse(readFileSync(join(dir, 'package.json'), 'utf8'))
      lock = JSON.parse(readFileSync(join(dir, 'package-lock.json'), 'utf8'))
    } catch (error) {
      console.error(`override-check-npm: ${dir}: ${error.message}`)
      process.exit(2)
    }
    const app = dir.replace(/\/$/, '').split('/').pop()
    for (const { name, status, detail } of checkOverrides(pkg, lock, semver)) {
      if (status === 'removable') removable = true
      console.log(`npm     ${`${app} ${name}`.padEnd(30)} ${status.padEnd(10)} ${detail}`)
    }
  }
  process.exit(removable ? 1 : 0)
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  const args = process.argv.slice(2)
  if (args.length === 0 || args[0] === '-h' || args[0] === '--help') {
    console.log(HELP)
    console.log("Reports each package.json override as needed or removable, from the lockfile's declared ranges.")
    process.exit(args.length === 0 ? 2 : 0)
  }
  main(args)
}
