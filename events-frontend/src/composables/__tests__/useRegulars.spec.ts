import { beforeEach, describe, expect, it, vi } from 'vitest'
import { effectScope, nextTick, ref } from 'vue'
import { flushPromises } from '@vue/test-utils'

type Init = { params: { query: Record<string, string> } }

const { getMock } = vi.hoisted(() => ({
  getMock: vi.fn<(path: string, init: Init) => Promise<unknown>>(),
}))

vi.mock('@/api/client', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/client')>()),
  api: { GET: getMock },
  unwrap: (promise: Promise<unknown>) => promise,
}))

const { useRegulars } = await import('@/composables/useRegulars')

describe('useRegulars', () => {
  beforeEach(() => getMock.mockReset())

  it('waits for the slug, then asks by subject, with `with` only when given', async () => {
    getMock.mockResolvedValue([{ slug: 'lido', name: 'Lido', monthCount: 3 }])
    const slug = ref<string | undefined>(undefined)
    const scope = effectScope()
    const [promoters, venues] = scope.run(() => [
      useRegulars('artist', () => slug.value),
      useRegulars('artist', () => slug.value, 'venue'),
    ])!
    expect(getMock).not.toHaveBeenCalled()

    slug.value = 'maeckes'
    await nextTick()
    await flushPromises()

    expect(getMock.mock.calls.map(([, init]) => init.params.query)).toEqual([
      { artist: 'maeckes' },
      { artist: 'maeckes', with: 'venue' },
    ])
    expect(venues?.value.map((regular) => regular.slug)).toEqual(['lido'])
    expect(promoters?.value).toHaveLength(1)
    scope.stop()
  })
})
