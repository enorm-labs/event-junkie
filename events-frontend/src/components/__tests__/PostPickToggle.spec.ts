import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

const account = vi.hoisted(() => ({
  prepareCsrf: vi.fn<() => Promise<void>>(),
  fetchSession: vi.fn<() => Promise<unknown>>(),
  fetchPostPicks: vi.fn<() => Promise<string[]>>(),
  addPostPick: vi.fn<(slug: string) => Promise<void>>(),
  removePostPick: vi.fn<(slug: string) => Promise<void>>(),
}))
vi.mock('@/api/account', () => account)

const { default: PostPickToggle } = await import('@/components/PostPickToggle.vue')
const { setSession } = await import('@/composables/useSession')

const me = { email: 'ada@example.com', locale: 'en', canPickPosts: true }
let wrapper: VueWrapper | undefined

beforeEach(async () => {
  vi.resetAllMocks()
  account.prepareCsrf.mockResolvedValue()
  account.addPostPick.mockResolvedValue()
  account.removePostPick.mockResolvedValue()
  account.fetchPostPicks.mockResolvedValue([])
  setSession(null)
  // The sign-out must reach the watcher before the next test signs in as the same account.
  await flushPromises()
})
afterEach(() => {
  wrapper?.unmount()
  wrapper = undefined
})

async function mountAs(session: object | null) {
  wrapper = mount(PostPickToggle, { props: { slug: 'tonight' } })
  setSession(session as never)
  await flushPromises()
  return wrapper
}

const button = (view: VueWrapper) => view.find('[data-testid="post-pick"]')

describe('PostPickToggle', () => {
  it('shows nothing and asks nothing signed out or without the flag', async () => {
    const view = await mountAs(null)
    expect(button(view).exists()).toBe(false)

    setSession({ ...me, canPickPosts: false } as never)
    await flushPromises()
    expect(button(view).exists()).toBe(false)
    expect(account.fetchPostPicks).not.toHaveBeenCalled()
  })

  it('picks the event and takes it off again', async () => {
    const view = await mountAs(me)
    expect(button(view).attributes('aria-pressed')).toBe('false')

    await button(view).trigger('click')
    await flushPromises()
    expect(account.addPostPick).toHaveBeenCalledExactlyOnceWith('tonight')
    expect(button(view).attributes('aria-pressed')).toBe('true')

    await button(view).trigger('click')
    await flushPromises()
    expect(account.removePostPick).toHaveBeenCalledExactlyOnceWith('tonight')
    expect(button(view).attributes('aria-pressed')).toBe('false')
  })

  it('shows an earlier pick as pressed', async () => {
    account.fetchPostPicks.mockResolvedValue(['tonight'])
    expect(button(await mountAs(me)).attributes('aria-pressed')).toBe('true')
  })

  it('says so when the write fails and leaves the button as it was', async () => {
    account.addPostPick.mockRejectedValue(new Error('offline'))
    const view = await mountAs(me)

    await button(view).trigger('click')
    await flushPromises()
    expect(view.get('[role="status"]').text()).toBe('That did not work. Please try again.')
    expect(button(view).attributes('aria-pressed')).toBe('false')
  })

  it('loads the picks again for a second sign-in, after the first page closed', async () => {
    await mountAs(me)
    wrapper?.unmount()
    setSession(null)
    await flushPromises()

    account.fetchPostPicks.mockResolvedValue(['tonight'])
    const view = await mountAs({ ...me, email: 'grace@example.com' })
    expect(button(view).attributes('aria-pressed')).toBe('true')
  })

  it('drops picks that arrive after their account signed out', async () => {
    let answer: (slugs: string[]) => void = () => {}
    account.fetchPostPicks.mockReturnValue(new Promise((resolve) => (answer = resolve)))
    await mountAs(me)

    account.fetchPostPicks.mockResolvedValue([])
    setSession({ ...me, email: 'grace@example.com' } as never)
    await flushPromises()
    answer(['tonight'])
    await flushPromises()
    expect(button(wrapper!).attributes('aria-pressed')).toBe('false')
  })
})
