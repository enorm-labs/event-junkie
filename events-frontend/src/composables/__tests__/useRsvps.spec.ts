import { expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import type { RsvpStatus } from '@/api/account'

const { fetchRsvps } = vi.hoisted(() => ({
  fetchRsvps: vi.fn<() => Promise<Record<string, RsvpStatus>>>(),
}))
vi.mock('@/api/account', () => ({
  fetchSession: () => Promise.resolve(null),
  fetchRsvps,
}))

const { setSession } = await import('@/composables/useSession')
const { useRsvps } = await import('@/composables/useRsvps')

const account = (email: string) => ({ email }) as Parameters<typeof setSession>[0]
const Page = defineComponent({ setup: useRsvps, render: () => null })

it('follows the account after the first component that asked has unmounted', async () => {
  const first = mount(Page)
  await flushPromises()
  fetchRsvps.mockResolvedValue({ tonight: 'going' })
  setSession(account('a@example.com'))
  await flushPromises()
  expect(first.vm.statuses).toEqual({ tonight: 'going' })
  first.unmount()

  setSession(null)
  await flushPromises()
  const second = mount(Page)
  await flushPromises()
  expect(second.vm.statuses).toEqual({})

  fetchRsvps.mockResolvedValue({ tomorrow: 'interested' })
  setSession(account('b@example.com'))
  await flushPromises()
  expect(second.vm.statuses).toEqual({ tomorrow: 'interested' })
  second.unmount()
})

it('drops an answer that arrives after its account signed out', async () => {
  setSession(null)
  const page = mount(Page)
  await flushPromises()
  let answer: (found: Record<string, RsvpStatus>) => void = () => {}
  fetchRsvps.mockReturnValue(new Promise((resolve) => (answer = resolve)))
  setSession(account('a@example.com'))
  await flushPromises()

  fetchRsvps.mockResolvedValue({ tomorrow: 'interested' })
  setSession(account('b@example.com'))
  await flushPromises()
  answer({ tonight: 'going' })
  await flushPromises()
  expect(page.vm.statuses).toEqual({ tomorrow: 'interested' })
  page.unmount()
})
