import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h } from 'vue'
import type { SeriesFollow } from '@/api/types'

const account = vi.hoisted(() => ({
  prepareCsrf: vi.fn<() => Promise<void>>(),
  unfollow: vi.fn<(kind: string, slug: string) => Promise<void>>(),
  setNotify: vi.fn<(kind: string, slug: string, notify: string) => Promise<void>>(),
}))
vi.mock('@/api/account', () => account)

const { default: SeriesFollowList } = await import('@/components/SeriesFollowList.vue')

const Page = defineComponent({ render: () => h('p') })

function night(over: Partial<SeriesFollow> = {}): SeriesFollow {
  return {
    id: '11111111-0000-4000-8000-000000000001',
    name: 'Jamsession',
    venueSlug: 'jazzkeller',
    venueName: 'Jazzkeller',
    nextSlug: '2026-12-20-jazzkeller-jamsession',
    notify: 'off',
    followedAt: '2026-12-01T10:00:00Z',
    ...over,
  }
}

beforeEach(() => {
  vi.resetAllMocks()
  account.prepareCsrf.mockResolvedValue()
  account.unfollow.mockResolvedValue()
})

async function mountList(nights: SeriesFollow[], bells = false) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:locale(en|de)/:rest(.*)', component: Page }],
  })
  await router.push('/en/following?tab=follows')
  const view = mount(SeriesFollowList, {
    props: { nights, bells },
    global: { plugins: [router], stubs: { FollowBell: true } },
  })
  await flushPromises()
  return view
}

describe('SeriesFollowList', () => {
  it('links each night to its next date, and unfollows one by its id', async () => {
    const view = await mountList([night()])

    expect(view.find('h2').text()).toBe('Recurring nights (1)')
    expect(view.find('a').attributes('href')).toBe('/en/events/2026-12-20-jazzkeller-jamsession')
    expect(view.find('li').text()).toContain('Jazzkeller · Recurring night')
    const remove = view.find('li button')
    expect(remove.attributes('aria-label')).toBe('Unfollow Jamsession')
    await remove.trigger('click')
    await flushPromises()

    expect(account.unfollow).toHaveBeenCalledWith(
      'series-follow',
      '11111111-0000-4000-8000-000000000001',
    )
    expect(view.emitted('change')).toHaveLength(1)
  })

  it('keeps a night with no announced date, without a link', async () => {
    const view = await mountList([night({ nextSlug: null })])

    expect(view.find('a').exists()).toBe(false)
    expect(view.find('li').text()).toContain('No date announced')
  })

  it('rings by the id, and only where the site sends push', async () => {
    expect((await mountList([night()])).find('follow-bell-stub').exists()).toBe(false)
    const bell = (await mountList([night({ notify: 'instant' })], true)).find('follow-bell-stub')

    expect(bell.attributes('kind')).toBe('series-follow')
    expect(bell.attributes('slug')).toBe('11111111-0000-4000-8000-000000000001')
    expect(bell.attributes('initially')).toBe('instant')
  })

  it('draws nothing when no night is followed', async () => {
    expect((await mountList([])).html()).toBe('<!--v-if-->')
  })

  it('says why a removal failed', async () => {
    account.unfollow.mockRejectedValue(new Error('down'))
    const view = await mountList([night()])

    await view.find('li button').trigger('click')
    await flushPromises()

    expect(view.text()).toContain('That did not work')
    expect(view.emitted('change')).toBeUndefined()
  })
})
