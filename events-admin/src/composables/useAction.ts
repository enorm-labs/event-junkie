import { ref, type Ref } from 'vue'

import { errorText } from '@/lib/errorText'

/**
 * Wraps a write in reactive `busy` / `error` state, the counterpart of [useLoad] for a button.
 * `run(fn)` clears the error, sets `busy` while [fn] runs, and resolves `true` when it succeeded;
 * a failure sets `error` to its text and resolves `false`, so nothing throws into the template.
 * Pass [error] to share one message with the component's other requests.
 */
export function useAction(error: Ref<string | null> = ref(null)) {
  const busy = ref(false)

  async function run(fn: () => Promise<unknown>): Promise<boolean> {
    busy.value = true
    error.value = null
    try {
      await fn()
      return true
    } catch (e) {
      error.value = errorText(e)
      return false
    } finally {
      busy.value = false
    }
  }

  return { busy, error, run }
}
