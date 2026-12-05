#!/usr/bin/env node
//
// deployment-status-test.mjs — asserts what the script in deployment-status.yml decides: which Flux event turns a run
// red, and which stays green. The workflow runs only on a `repository_dispatch` from the cluster, so no pull request
// runs it, and this replay is the one run of its rules before a merge (#6024).
//
// Usage: scripts/deployment-status-test.mjs [<workflow file>]
//
// Cuts the `script: |` block out of the step with `id: record` and runs it against a Deployments API held in memory.
// The API is a model of GitHub's answers: the test proves the script's rules, not the shapes the real API returns.
// Reaches no network and writes nothing. Exit 1 when a case differs, 2 when the block is not found.

import { readFileSync } from 'node:fs'

const HELP = 'Usage: scripts/deployment-status-test.mjs [<workflow file>]'
const arg = process.argv[2]
if (arg === '-h' || arg === '--help') {
  console.log(HELP)
  console.log('Replays Flux events against the script in deployment-status.yml and asserts green, failure or downgrade.')
  process.exit(0)
}
const WORKFLOW = arg ?? '.github/workflows/deployment-status.yml'

function scriptBlock(path) {
  const lines = readFileSync(path, 'utf8').split('\n')
  const step = lines.findIndex((line) => /^\s*id: record\s*$/.test(line))
  const key = lines.findIndex((line, index) => index > step && /^\s*script: \|\s*$/.test(line))
  if (step < 0 || key < 0) {
    console.error(`${path}: no step with \`id: record\` and a \`script: |\` block`)
    process.exit(2)
  }
  const indent = lines[key].search(/\S/)
  const body = []
  for (const line of lines.slice(key + 1)) {
    if (line.trim() !== '' && line.search(/\S/) <= indent) break
    body.push(line)
  }
  if (body.every((line) => line.trim() === '')) {
    console.error(`${path}: the \`script: |\` block of the step \`record\` is empty`)
    process.exit(2)
  }
  return body.join('\n')
}

const AsyncFunction = Object.getPrototypeOf(async () => {}).constructor
const run = new AsyncFunction('github', 'context', 'core', scriptBlock(WORKFLOW))

// One environment's history. Deployments and statuses share one id sequence, so a higher id is a later write.
function cluster() {
  const deployments = []
  const statusesOf = new Map()
  let nextId = 1
  const listDeployments = async ({ environment, sha }) => ({
    data: deployments.filter((d) => d.environment === environment && (!sha || d.sha === sha)).sort((a, b) => b.id - a.id),
  })
  const listDeploymentStatuses = async ({ deployment_id }) => ({ data: statusesOf.get(deployment_id) ?? [] })
  const github = {
    paginate: async (method, args) => (await method(args)).data,
    rest: {
      repos: {
        getCommit: async ({ ref }) => ({ data: { sha: `sha-${ref}`.padEnd(40, '0') } }),
        listDeployments,
        listDeploymentStatuses,
        createDeployment: async ({ ref, environment, payload }) => {
          const deployment = { id: nextId++, sha: ref, environment, payload }
          deployments.push(deployment)
          statusesOf.set(deployment.id, [])
          return { data: deployment }
        },
        createDeploymentStatus: async ({ deployment_id, state, description }) => {
          statusesOf.get(deployment_id).push({ id: nextId++, state, description })
          return { data: {} }
        },
      },
    },
  }

  return async function event(revision, reason) {
    let failed = null
    const summary = { addHeading: () => summary, addTable: () => summary, write: async () => {} }
    const core = {
      setFailed: (message) => {
        failed = message
      },
      info: () => {},
      warning: () => {},
      setOutput: () => {},
      summary,
    }
    const severity = /Failed$/.test(reason) ? 'error' : 'info'
    const metadata = { env: 'production', revision, cluster: 'production' }
    const context = {
      payload: { client_payload: { reason, severity, message: 'msg', metadata } },
      repo: { owner: 'o', repo: 'r' },
      serverUrl: 'https://example.invalid',
      runId: 1,
    }
    await run(github, context, core)
    if (failed === null) return 'green'
    return /went down/.test(failed) ? 'downgrade' : 'failure'
  }
}

let cases = 0
let failures = 0

// Each step is [revision, Flux reason, the outcome the run must have].
async function scenario(name, steps) {
  console.log(name)
  const event = cluster()
  for (const [revision, reason, wanted] of steps) {
    const got = await event(revision, reason)
    cases++
    if (got !== wanted) failures++
    const version = revision.split('+')[0]
    console.log(`  ${got === wanted ? 'ok  ' : 'FAIL'} ${version} ${reason}: ${got}${got === wanted ? '' : `, wanted ${wanted}`}`)
  }
}

const OLD = '0.103.1+aaa'
const BROKEN = '0.104.0+bbb'
const attempt = (failure) => [
  [BROKEN, 'Progressing', 'green'],
  [BROKEN, 'UpgradeFailed', failure],
  [OLD, 'RollbackSucceeded', 'green'],
]

await scenario('A failed upgrade with two retries is red once, and no rollback is a downgrade (#4499, #5996)', [
  [OLD, 'Progressing', 'green'],
  [OLD, 'UpgradeSucceeded', 'green'],
  ...attempt('failure'),
  ...attempt('green'),
  ...attempt('green'),
])

await scenario('A failed helm test is red, and the rollback after it is green', [
  [OLD, 'UpgradeSucceeded', 'green'],
  ['0.104.1+ccc', 'UpgradeSucceeded', 'green'],
  ['0.104.1+ccc', 'TestFailed', 'failure'],
  [OLD, 'RollbackSucceeded', 'green'],
])

await scenario('A downgrade is red once each time it occurs', [
  ['0.104.2+ddd', 'UpgradeSucceeded', 'green'],
  ['0.95.2+eee', 'Progressing', 'downgrade'],
  ['0.95.2+eee', 'UpgradeSucceeded', 'green'],
  ['0.104.2+ddd', 'UpgradeSucceeded', 'green'],
  ['0.95.2+eee', 'Progressing', 'downgrade'],
  ['0.95.2+eee', 'UpgradeSucceeded', 'green'],
])

await scenario('A snapshot is below its release, and below a later snapshot of the same version', [
  ['0.104.2+ddd', 'UpgradeSucceeded', 'green'],
  ['0.104.2-snapshot.20261204113344.g1a2b3c4+fff', 'Progressing', 'downgrade'],
  ['0.105.0-snapshot.20261205080000.g2b3c4d5+aab', 'UpgradeSucceeded', 'green'],
  ['0.105.0-snapshot.20261205070000.g3c4d5e6+aac', 'UpgradeSucceeded', 'downgrade'],
])

if (failures) {
  console.error(`${failures} of ${cases} cases differ. The script in ${WORKFLOW} decides differently from what this test expects.`)
  process.exit(1)
}
console.log(`The script in ${WORKFLOW} decides all ${cases} cases as expected.`)
