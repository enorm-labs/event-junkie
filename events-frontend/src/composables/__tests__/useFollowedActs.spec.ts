import { beforeEach, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'

type Found = { kind: string; slug: string }[]

const { fetchFollows } = vi.hoisted(() => ({ fetchFollows: vi.fn<() => Promise<Found>>() }))
vi.mock('@/api/account', () => ({
  fetchSession: () => Promise.resolve(null),
  fetchFollows,
}))

const { setSession } = await import('@/composables/useSession')
const { useFollowedActs } = await import('@/composables/useFollowedActs')

const account = (email: string) => ({ email }) as Parameters<typeof setSession>[0]
const artist = (slug: string) => ({ kind: 'artist', slug })
const Page = defineComponent({
  props: { wanted: { type: Boolean, default: true } },
  setup: (props) => useFollowedActs(() => props.wanted),
  render: () => null,
})
const slugs = (page: { vm: { followedActs: ReadonlySet<string> } }) => [...page.vm.followedActs]

beforeEach(() => {
  setSession(null)
  fetchFollows.mockReset()
})

it('answers the followed artists, without venues and promoters', async () => {
  setSession(account('a@example.com'))
  fetchFollows.mockResolvedValue([artist('ada'), { kind: 'venue', slug: 'mock-venue' }])
  const page = mount(Page)
  await flushPromises()
  expect(slugs(page)).toEqual(['ada'])
  page.unmount()
})

it('asks nothing signed out or while nothing wants it', async () => {
  const page = mount(Page, { props: { wanted: false } })
  await flushPromises()
  setSession(account('a@example.com'))
  await flushPromises()
  expect(fetchFollows).not.toHaveBeenCalled()

  fetchFollows.mockResolvedValue([artist('ada')])
  await page.setProps({ wanted: true })
  await flushPromises()
  expect(slugs(page)).toEqual(['ada'])
  page.unmount()
})

it('shares one request between components that mount together, and asks again on the next page', async () => {
  setSession(account('a@example.com'))
  fetchFollows.mockResolvedValue([artist('ada')])
  const pages = [mount(Page), mount(Page)]
  await flushPromises()
  expect(fetchFollows).toHaveBeenCalledTimes(1)
  expect(pages.map(slugs)).toEqual([['ada'], ['ada']])
  pages.forEach((page) => page.unmount())

  fetchFollows.mockResolvedValue([artist('ada'), artist('berta')])
  const next = mount(Page)
  await flushPromises()
  expect(slugs(next)).toEqual(['ada', 'berta'])
  next.unmount()
})

it('is empty after a failed request, and after a sign-out', async () => {
  setSession(account('a@example.com'))
  fetchFollows.mockRejectedValueOnce(new Error('503'))
  const failed = mount(Page)
  await flushPromises()
  expect(slugs(failed)).toEqual([])
  failed.unmount()

  fetchFollows.mockResolvedValue([artist('ada')])
  const page = mount(Page)
  await flushPromises()
  expect(slugs(page)).toEqual(['ada'])
  setSession(null)
  expect(slugs(page)).toEqual([])
  page.unmount()
})

it('drops an answer that arrives after another account signed in', async () => {
  let answer: (found: Found) => void = () => {}
  fetchFollows.mockReturnValueOnce(new Promise((resolve) => (answer = resolve)))
  setSession(account('a@example.com'))
  const page = mount(Page)
  await flushPromises()

  fetchFollows.mockResolvedValue([artist('berta')])
  setSession(account('b@example.com'))
  await flushPromises()
  answer([artist('ada')])
  await flushPromises()
  expect(slugs(page)).toEqual(['berta'])
  page.unmount()
})
