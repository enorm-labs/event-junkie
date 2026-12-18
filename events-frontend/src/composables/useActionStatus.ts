import { ref } from 'vue'

type Source = 'share' | 'report'

/**
 * The action row's status line and which action wrote it: Share or the report (#5605). Closing the
 * line hands focus back to that button, because the close button goes with the line (#6875).
 */
export function useActionStatus(focus: Record<Source, () => void>) {
  const status = ref('')
  let from: Source = 'share'

  function write(text: string, source: Source) {
    status.value = text
    if (text) from = source
  }

  return { status, write, returnFocus: () => focus[from]() }
}
