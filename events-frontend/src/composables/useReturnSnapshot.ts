import { onBeforeUnmount, onMounted } from 'vue'

interface Snapshot {
  token: number
  scope: string
  value: unknown
}

// Memory only, never stored on the device. The history entry carries just the token, so a fresh
// visit or a reload starts empty.
const snapshots = new Map<string, Snapshot>()
let lastToken = 0

/**
 * Back to a view repaints what it showed, in the same tick. The router's restored scroll then has
 * the height to land on (#1111); the view refetches behind it. `scope` names what the snapshot
 * depends on, such as the account, so a snapshot for another scope is never restored.
 */
export function useReturnSnapshot<T>(key: string, scope: () => string) {
  const stateKey = `returnSnapshot:${key}`
  const last = snapshots.get(key)
  const hit = last && window.history.state?.[stateKey] === last.token && last.scope === scope()
  const token = hit ? last.token : ++lastToken

  onMounted(() => window.history.replaceState({ ...window.history.state, [stateKey]: token }, ''))

  return {
    restored: hit ? (last.value as T) : undefined,
    /** On leaving, keep what `value` returns; `undefined` (an error, say) keeps nothing. */
    keepOnLeave(value: () => T | undefined) {
      onBeforeUnmount(() => {
        const kept = value()
        if (kept === undefined) snapshots.delete(key)
        else snapshots.set(key, { token, scope: scope(), value: kept })
      })
    },
  }
}
