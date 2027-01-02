import { ref, watch, type Ref } from 'vue'

/**
 * A ref kept on the history entry, beside the router's scroll position. Back to the page finds the value the visitor
 * left, and a fresh visit starts at `initial`. Nothing is stored on the device beyond the tab's own history.
 */
export function useHistoryState<T>(key: string, initial: T): Ref<T> {
  const kept: unknown = window.history.state?.[key]
  const value = ref(typeof kept === typeof initial ? kept : initial) as Ref<T>
  // At once, because the router reads the entry's state when it leaves.
  watch(
    value,
    (next) => window.history.replaceState({ ...window.history.state, [key]: next }, ''),
    { flush: 'sync' },
  )
  return value
}
