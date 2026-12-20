import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { ApiError } from '@/api/client'

const account = vi.hoisted(() => ({
  prepareCsrf: vi.fn<() => Promise<void>>(),
  fetchSession: vi.fn<() => Promise<unknown>>(),
  addFeaturedPick: vi.fn<(slug: string) => Promise<void>>(),
  removeFeaturedPick: vi.fn<(slug: string) => Promise<void>>(),
}))
vi.mock('@/api/account', () => account)

const { default: FeaturedPickToggle } = await import('@/components/FeaturedPickToggle.vue')
const { setSession } = await import('@/composables/useSession')

const me = { email: 'ada@example.com', locale: 'en', canPickFeatured: true }
let wrapper: VueWrapper | undefined

beforeEach(async () => {
  vi.resetAllMocks()
  account.prepareCsrf.mockResolvedValue()
  account.addFeaturedPick.mockResolvedValue()
  account.removeFeaturedPick.mockResolvedValue()
  setSession(null)
  await flushPromises()
})
afterEach(() => {
  wrapper?.unmount()
  wrapper = undefined
})

/** Mounts the toggle the way the event page does: `featured` follows `update:featured`. */
async function mountAs(session: object | null, featured = false) {
  wrapper = mount(FeaturedPickToggle, {
    props: {
      slug: 'tonight',
      featured,
      'onUpdate:featured': (value: boolean) => wrapper!.setProps({ featured: value }),
    },
  })
  setSession(session as never)
  await flushPromises()
  return wrapper
}

const button = (view: VueWrapper) => view.find('[data-testid="featured-pick"]')

describe('FeaturedPickToggle', () => {
  it('shows nothing signed out, or without the flag', async () => {
    const view = await mountAs(null)
    expect(button(view).exists()).toBe(false)

    setSession({ ...me, canPickFeatured: false } as never)
    await flushPromises()
    expect(button(view).exists()).toBe(false)
  })

  it('sets the pick and clears it again', async () => {
    const view = await mountAs(me)
    expect(button(view).attributes('aria-pressed')).toBe('false')

    await button(view).trigger('click')
    await flushPromises()
    expect(account.addFeaturedPick).toHaveBeenCalledExactlyOnceWith('tonight')
    expect(view.emitted('update:featured')).toEqual([[true]])
    expect(button(view).attributes('aria-pressed')).toBe('true')

    await button(view).trigger('click')
    await flushPromises()
    expect(account.removeFeaturedPick).toHaveBeenCalledExactlyOnceWith('tonight')
    expect(button(view).attributes('aria-pressed')).toBe('false')
  })

  it('clears a pick the admin app set', async () => {
    const view = await mountAs(me, true)
    await button(view).trigger('click')
    await flushPromises()
    expect(account.removeFeaturedPick).toHaveBeenCalledExactlyOnceWith('tonight')
    expect(account.addFeaturedPick).not.toHaveBeenCalled()
  })

  it('says why when the event is over, and leaves the button as it was', async () => {
    account.addFeaturedPick.mockRejectedValue(new ApiError(409, 'over'))
    const view = await mountAs(me)

    await button(view).trigger('click')
    await flushPromises()
    expect(view.get('[role="status"]').text()).toBe('This event is over, so it cannot be our pick.')
    expect(view.emitted('update:featured')).toBeUndefined()
    expect(button(view).attributes('aria-pressed')).toBe('false')
  })

  it('says so when the write fails for another reason', async () => {
    account.addFeaturedPick.mockRejectedValue(new Error('offline'))
    const view = await mountAs(me)

    await button(view).trigger('click')
    await flushPromises()
    expect(view.get('[role="status"]').text()).toBe('That did not work. Please try again.')
  })
})
