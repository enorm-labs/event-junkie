import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { mount } from '@vue/test-utils'
import { defineComponent, h, nextTick, ref } from 'vue'
import BaseDetailView from '@/components/BaseDetailView.vue'
import ShareMenu from '@/components/ShareMenu.vue'
import type { EventPage, EventSummary } from '@/api/types'
import type { PastEvents } from '@/composables/usePastEvents'
import type { ChosenDescription } from '@/lib/description'
import { eventSummary, pageOf } from '@/test/fixtures'

const stubs = {
  RouterLink: { template: '<a :href="to"><slot /></a>', props: ['to'] },
  EventCard: { template: '<article :data-slug="event.slug" />', props: ['event'] },
  EventRow: { template: '<article :data-slug="event.slug" />', props: ['event'] },
  CachedImage: true,
}

function page(...content: EventSummary[]): EventPage {
  return pageOf(content)
}

function pager(events: EventSummary[], more: Partial<PastEvents> = {}): PastEvents {
  return {
    events,
    count: events.length,
    hasMore: false,
    loadingMore: false,
    error: null,
    loadMore: vi.fn<() => Promise<void>>(async () => {}),
    ...more,
  }
}

function mountWith(
  events: EventPage,
  past: PastEvents,
  description: ChosenDescription | null = null,
  slots: Record<string, string> = {},
) {
  return mount(BaseDetailView, {
    props: {
      kind: 'Artist',
      loading: false,
      error: null,
      notFound: false,
      ready: true,
      notFoundText: '',
      name: 'Sesh Orka',
      events,
      eventsLoading: false,
      eventsError: null,
      emptyText: '',
      past,
      description,
    },
    slots,
    global: { stubs },
  })
}

function slugsIn(wrapper: ReturnType<typeof mountWith>, selector: string): string[] {
  return wrapper.findAll(`${selector} article`).map((card) => card.attributes('data-slug') ?? '')
}

describe('BaseDetailView', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-10-04T08:00:00Z'))
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('keeps past events collapsed under a heading with their count', () => {
    const over = eventSummary({ slug: 'last-week', eventDate: '2026-09-27' })

    const wrapper = mountWith(page(), pager([over], { count: 53 }))

    const details = wrapper.get('details')
    expect(details.attributes('open')).toBeUndefined()
    expect(details.get('summary').text()).toBe('Past events · 53')
    expect(slugsIn(wrapper, 'details')).toEqual(['last-week'])
  })

  it('offers Show more while more past events exist, and loads them on click', async () => {
    const past = pager([eventSummary({ slug: 'last-week' })], { hasMore: true })
    const wrapper = mountWith(page(), past)

    const button = wrapper.get('[data-testid="past-show-more"]')
    expect(button.text()).toBe('Show more')
    await button.trigger('click')

    expect(past.loadMore).toHaveBeenCalledOnce()
  })

  it('disables Show more while a page loads', () => {
    const wrapper = mountWith(
      page(),
      pager([eventSummary({ slug: 'a' })], { hasMore: true, loadingMore: true }),
    )

    expect(wrapper.get('[data-testid="past-show-more"]').attributes('disabled')).toBeDefined()
  })

  it('keeps Show more beside the error after a failed page', () => {
    const wrapper = mountWith(
      page(),
      pager([eventSummary({ slug: 'a' })], { hasMore: true, error: "Couldn't load past events." }),
    )

    expect(wrapper.get('details').text()).toContain("Couldn't load past events.")
    expect(wrapper.find('[data-testid="past-show-more"]').exists()).toBe(true)
  })

  it('drops Show more after the last page', () => {
    const wrapper = mountWith(page(), pager([eventSummary({ slug: 'a' })]))

    expect(wrapper.find('[data-testid="past-show-more"]').exists()).toBe(false)
  })

  // The page starts where the header does; the profile keeps the reading measure (#2828).
  it('takes the listings width and keeps the profile at the reading measure, left-aligned', () => {
    const wrapper = mountWith(
      page(eventSummary({ slug: 'wanda', eventDate: '2027-04-14' })),
      pager([]),
    )

    expect(wrapper.get('main').classes()).toEqual(expect.arrayContaining(['mx-auto', 'max-w-5xl']))
    const profile = wrapper.get('[data-testid="detail-profile"]')
    expect(profile.classes()).toContain('max-w-176')
    expect(profile.classes()).not.toContain('mx-auto')
    expect(profile.find('h1').text()).toBe('Sesh Orka')
  })

  it('hides the past section when no past event is left to show', () => {
    const wrapper = mountWith(page(eventSummary({ slug: 'heidegluhen-35' })), pager([]))

    expect(wrapper.find('details').exists()).toBe(false)
  })

  // design.instructions.md §1 forbids an eyebrow above a page title (#2662).
  it('offers Share in the header for the page, and no Share without its path (#5291)', () => {
    const shared = mount(BaseDetailView, {
      props: { ...mountWith(page(), pager([])).props(), pagePath: '/artists/sesh-orka' },
      global: { stubs: { ...stubs, FollowButton: true } },
    })

    const menu = shared.get('header').findComponent({ name: 'ShareMenu' })
    expect(menu.props('url')).toMatch(/\/artists\/sesh-orka$/)
    expect(menu.props('title')).toBe('Sesh Orka')
    expect(mountWith(page(), pager([])).findComponent({ name: 'ShareMenu' }).exists()).toBe(false)
  })

  it('opens the header on the h1, with no kind label above it', () => {
    const wrapper = mountWith(page(), pager([]))

    const header = wrapper.find('header')
    // The first element in the header, at any depth, is the h1.
    expect(header.element.querySelector('h1, p, span, a, button')?.tagName).toBe('H1')
    expect(header.text()).not.toContain('Artist')
  })

  describe('description', () => {
    const text = (value: string, lang: ChosenDescription['lang'] = 'de'): ChosenDescription => ({
      text: value,
      formatted: value,
      lang,
      machine: false,
      side: 'original',
    })
    const credit = { 'description-credit': '<p data-testid="credit">Text: Wikipedia</p>' }

    it('renders no paragraph and no credit without a description', () => {
      const wrapper = mountWith(page(), pager([]), null, credit)

      expect(wrapper.find('.text-prose').exists()).toBe(false)
      expect(wrapper.find('[data-testid="credit"]').exists()).toBe(false)
    })

    it('renders no paragraph and no credit for an empty text', () => {
      const wrapper = mountWith(page(), pager([]), text(''), credit)

      expect(wrapper.find('.text-prose').exists()).toBe(false)
      expect(wrapper.find('[data-testid="credit"]').exists()).toBe(false)
    })

    it('renders the text in its own language, line breaks kept, a long word broken anywhere', () => {
      const word = 'Donaudampfschifffahrtsgesellschaftskapitän'.repeat(5)
      const wrapper = mountWith(page(), pager([]), text(`${word}\nZweite Zeile`))

      const paragraph = wrapper.get('[data-testid="detail-profile"] p.text-prose')
      expect(paragraph.attributes('lang')).toBe('de')
      expect(paragraph.text()).toContain(word)
      expect(paragraph.classes()).toEqual(
        expect.arrayContaining(['whitespace-pre-line', 'wrap-anywhere']),
      )
    })

    it('declares no language it does not know', () => {
      const wrapper = mountWith(page(), pager([]), text('Unbekannt', null))

      expect(wrapper.get('p.text-prose').attributes('lang')).toBeUndefined()
    })

    it('puts the credit slot under the paragraph, before the default slot', () => {
      const wrapper = mountWith(page(), pager([]), text('Ein Text'), {
        ...credit,
        default: '<section data-testid="extras" />',
      })

      const block = wrapper.get('p.text-prose').element.parentElement
      expect(block?.lastElementChild?.getAttribute('data-testid')).toBe('credit')
      const extras = wrapper.get('[data-testid="extras"]').element
      expect(block?.compareDocumentPosition(extras)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
    })
  })

  describe('the action row status line (#6875)', () => {
    // A report button that focuses as the real one does; the real one needs a session.
    const ReportProblem = defineComponent({
      emits: ['update:status'],
      setup(_, { expose }) {
        const button = ref<HTMLButtonElement>()
        expose({ focus: () => button.value?.focus() })
        return () => h('button', { ref: button, 'data-testid': 'report-open' })
      },
    })

    async function withStatus(from: 'share' | 'report' = 'share') {
      const wrapper = mount(BaseDetailView, {
        props: {
          kind: 'Artist',
          loading: false,
          error: null,
          notFound: false,
          ready: true,
          notFoundText: '',
          name: 'Sesh Orka',
          events: page(),
          eventsLoading: false,
          eventsError: null,
          emptyText: '',
          followKind: 'artist',
          followSlug: 'sesh-orka',
          pagePath: '/artists/sesh-orka',
        },
        attachTo: document.body,
        global: { stubs: { ...stubs, FollowButton: true, ReportProblem } },
      })
      const writer = from === 'share' ? ShareMenu : ReportProblem
      wrapper.findComponent(writer).vm.$emit('update:status', 'Link copied.')
      await nextTick()
      expect(wrapper.get('[role="status"]').text()).toBe('Link copied.')
      return wrapper
    }

    it('is cleared when the page moves to another slug', async () => {
      const wrapper = await withStatus()

      await wrapper.setProps({ pagePath: '/artists/rafon', followSlug: 'rafon' })

      expect(wrapper.get('[role="status"]').text()).toBe('')
      wrapper.unmount()
    })

    it.each([
      ['share', 'button[aria-haspopup="menu"]'],
      ['report', '[data-testid="report-open"]'],
    ] as const)(
      'is cleared by its close button, which hands focus back to the %s button',
      async (from, trigger) => {
        const wrapper = await withStatus(from)

        await wrapper.get('[data-testid="action-status-close"]').trigger('click')

        expect(wrapper.get('[role="status"]').text()).toBe('')
        expect(wrapper.find('[data-testid="action-status-close"]').exists()).toBe(false)
        expect(document.activeElement).toBe(wrapper.get(trigger).element)
        wrapper.unmount()
      },
    )
  })
})
