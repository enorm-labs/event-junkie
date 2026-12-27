#!/usr/bin/env node
//
// override-check-npm-test.mjs — asserts what override-check-npm.mjs decides, against lockfiles held in memory.
//
// Usage: scripts/override-check-npm-test.mjs
//
// Needs semver from events-frontend/node_modules. Reaches no network and writes nothing. Exit 1 when a case differs.

import { createRequire } from 'node:module'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { checkOverrides } from './override-check-npm.mjs'

if (process.argv[2] === '-h' || process.argv[2] === '--help') {
  console.log('Usage: scripts/override-check-npm-test.mjs')
  console.log('Asserts needed, removable and unchecked overrides against lockfiles held in memory.')
  process.exit(0)
}

const REPO = join(dirname(fileURLToPath(import.meta.url)), '..')
const semver = createRequire(join(REPO, 'events-frontend', 'package.json'))('semver')

const lock = (packages) => ({ packages: { '': { name: 'app' }, ...packages } })

const cases = [
  {
    title: 'one dependent below the floor keeps it',
    pkg: { overrides: { glob: '^14.0.3' } },
    lock: lock({
      'node_modules/cacache': { dependencies: { glob: '^13.0.0' } },
      'node_modules/js-beautify': { dependencies: { glob: '^14.1.0' } },
    }),
    want: [['glob', 'needed', /\^13\.0\.0 -> \^14\.0\.3, asked by cacache$/]],
  },
  {
    title: 'every dependent at or above the floor frees it',
    pkg: { overrides: { minimatch: '^11.0.3' } },
    lock: lock({
      'node_modules/eslint': { dependencies: { minimatch: '^11.0.5' } },
      'node_modules/a/node_modules/b': { optionalDependencies: { minimatch: '>=11.0.3' } },
    }),
    want: [['minimatch', 'removable', /at or above 11\.0\.3/]],
  },
  {
    title: 'a nested dependent is named without its path, and the lowest is reported',
    pkg: { overrides: { tar: '^8.0.4' } },
    lock: lock({
      'node_modules/pacote': { dependencies: { tar: '^7.4.3' } },
      'node_modules/x/node_modules/node-gyp': { peerDependencies: { tar: '^6.0.0' } },
    }),
    want: [['tar', 'needed', /\^6\.0\.0 .*asked by node-gyp, and 1 more dependent\(s\)$/]],
  },
  {
    title: 'nothing depends on it',
    pkg: { overrides: { glob: '^14.0.3' } },
    lock: lock({}),
    want: [['glob', 'removable', /no package/]],
  },
  {
    title: 'an alias range keeps it, because it cannot be compared',
    pkg: { overrides: { glob: '^14.0.3' } },
    lock: lock({ 'node_modules/y': { dependencies: { glob: 'npm:other@1' } } }),
    want: [['glob', 'needed', /npm:other@1/]],
  },
  {
    title: 'a nested override is not checked',
    pkg: { overrides: { foo: { bar: '1.0.0' } } },
    lock: lock({}),
    want: [['foo', 'unchecked', /not a version range/]],
  },
]

let failed = 0
for (const { title, pkg, lock: lockfile, want } of cases) {
  const got = checkOverrides(pkg, lockfile, semver)
  const ok =
    got.length === want.length &&
    want.every(([name, status, detail], i) => got[i].name === name && got[i].status === status && detail.test(got[i].detail))
  if (!ok) {
    failed += 1
    console.error(`FAIL ${title}\n  got ${JSON.stringify(got)}`)
  }
}
console.log(`${cases.length - failed}/${cases.length} passed`)
process.exit(failed > 0 ? 1 : 0)
