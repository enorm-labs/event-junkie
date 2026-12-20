import { expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import type { OpenReport } from '@/api/account'

const { fetchReports } = vi.hoisted(() => ({
  fetchReports: vi.fn<() => Promise<Record<string, OpenReport>>>(),
}))
vi.mock('@/api/account', () => ({
  fetchSession: () => Promise.resolve(null),
  fetchReports,
}))

const { setSession } = await import('@/composables/useSession')
const { useReports } = await import('@/composables/useReports')

const account = (email: string) => ({ email, canReport: true }) as Parameters<typeof setSession>[0]
const report = (note: string): OpenReport => ({ problems: [], note })
const Page = defineComponent({ setup: useReports, render: () => null })

it('follows the account after the first component that asked has unmounted', async () => {
  const first = mount(Page)
  await flushPromises()
  fetchReports.mockResolvedValue({ 'events/tonight': report('from A') })
  setSession(account('a@example.com'))
  await flushPromises()
  expect(first.vm.reports).toEqual({ 'events/tonight': report('from A') })
  first.unmount()

  setSession(null)
  await flushPromises()
  const second = mount(Page)
  await flushPromises()
  expect(second.vm.reports).toEqual({})

  fetchReports.mockResolvedValue({ 'events/tomorrow': report('from B') })
  setSession(account('b@example.com'))
  await flushPromises()
  expect(second.vm.reports).toEqual({ 'events/tomorrow': report('from B') })
  second.unmount()
})

it('drops an answer that arrives after its account signed out', async () => {
  setSession(null)
  const page = mount(Page)
  await flushPromises()
  let answer: (found: Record<string, OpenReport>) => void = () => {}
  fetchReports.mockReturnValue(new Promise((resolve) => (answer = resolve)))
  setSession(account('a@example.com'))
  await flushPromises()

  fetchReports.mockResolvedValue({ 'events/tomorrow': report('from B') })
  setSession(account('b@example.com'))
  await flushPromises()
  answer({ 'events/tonight': report('from A') })
  await flushPromises()
  expect(page.vm.reports).toEqual({ 'events/tomorrow': report('from B') })
  page.unmount()
})
