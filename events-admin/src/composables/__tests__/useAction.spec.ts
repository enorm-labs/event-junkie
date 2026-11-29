import { describe, expect, it } from 'vitest'
import { ref } from 'vue'

import { useAction } from '../useAction'

describe('useAction', () => {
  it('is busy while the action runs and resolves true when it succeeds', async () => {
    const { busy, error, run } = useAction()
    let busyDuring = false

    const ok = await run(async () => {
      busyDuring = busy.value
    })

    expect(ok).toBe(true)
    expect(busyDuring).toBe(true)
    expect(busy.value).toBe(false)
    expect(error.value).toBeNull()
  })

  it('shows the error text, resolves false and clears the error on the next run', async () => {
    const { busy, error, run } = useAction()

    const failed = await run(async () => {
      throw new Error('PUT /api/admin/events/7: HTTP 409')
    })

    expect(failed).toBe(false)
    expect(error.value).toBe('PUT /api/admin/events/7: HTTP 409')
    expect(busy.value).toBe(false)

    await run(async () => {})
    expect(error.value).toBeNull()
  })

  it('writes to an error the component shares with its other requests', async () => {
    const shared = ref<string | null>('an older message')
    const { error, run } = useAction(shared)

    await run(async () => {
      throw 'refused'
    })

    expect(error).toBe(shared)
    expect(shared.value).toBe('refused')
  })
})
