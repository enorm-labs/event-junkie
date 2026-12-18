import { afterEach, describe, expect, it } from 'vitest'

import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import EventMoreDates from '@/components/EventMoreDates.vue'
import type { SeriesDate } from '@/api/types'
import { i18n } from '@/i18n'

/** The other dates of the same night on the event page (#6931). */

const year = new Date().getFullYear()

function date(slug: string, eventDate: string, extra: Partial<SeriesDate> = {}): SeriesDate {
  return { slug, eventDate, status: 'SCHEDULED', soldOut: false, ...extra }
}

function render(dates: SeriesDate[], followable = false) {
  return mount(EventMoreDates, {
    props: { dates, slug: 'jam-0', title: 'Jamsession', followable },
    global: { plugins: [i18n], stubs: { RouterLink: RouterLinkStub, FollowButton: true } },
  })
}

afterEach(() => {
  i18n.global.locale.value = 'en'
})

describe('EventMoreDates', () => {
  it('renders nothing for a one-off', () => {
    expect(render([]).find('[data-testid="more-dates"]').exists()).toBe(false)
  })

  it('links each date, with its start time and a sold-out mark', () => {
    const wrapper = render([
      date('jam-1', `${year}-12-20`, { startTime: '20:00:00' }),
      date('jam-2', `${year}-12-27`, { soldOut: true }),
    ])

    const links = wrapper.findAllComponents(RouterLinkStub)
    expect(links.map((link) => link.props('to'))).toEqual(['/en/events/jam-1', '/en/events/jam-2'])
    expect(links[0]!.text()).toContain('20:00')
    expect(wrapper.findAll('li')[1]!.text()).toContain('Sold out')
    expect(wrapper.find('h2').text()).toBe('More dates')
  })

  it('lists each date as a row: the weekday, the day and month, then the start time', () => {
    const row = render([date('jam-1', '2031-02-03', { startTime: '20:30:00' })])
      .find('li')
      .findAll('span')
      .map((span) => span.text())

    expect(row).toEqual(['Mon', 'Feb 3, 2031', '20:30'])
  })

  it('shows the next four of a long run, and the rest on a press', async () => {
    const dates = Array.from({ length: 9 }, (_, i) =>
      date(`jam-${i + 1}`, `2031-02-${String(3 + i).padStart(2, '0')}`),
    )
    const wrapper = render(dates)

    expect(wrapper.findAll('li')).toHaveLength(4)
    const all = wrapper.findAll('button').find((button) => button.text() === 'All 9 dates')!
    await all.trigger('click')
    await flushPromises()

    expect(wrapper.findAll('li')).toHaveLength(9)
    expect(wrapper.text()).not.toContain('All 9 dates')
  })

  it('shows a run of five whole, since a button for one more date is no shorter', () => {
    const dates = Array.from({ length: 5 }, (_, i) => date(`jam-${i + 1}`, `2031-02-0${3 + i}`))
    const wrapper = render(dates)

    expect(wrapper.findAll('li')).toHaveLength(5)
    expect(wrapper.find('button').exists()).toBe(false)
  })

  it('offers to follow the night only when it recurs (#6935)', () => {
    const dates = [date('jam-1', `${year}-12-20`)]

    expect(render(dates).find('follow-button-stub').exists()).toBe(false)
    const button = render(dates, true).find('follow-button-stub')
    expect(button.attributes('kind')).toBe('series')
    expect(button.attributes('slug')).toBe('jam-0')
    expect(button.attributes('label')).toBe('Follow this night')
  })

  it('reads in German', () => {
    i18n.global.locale.value = 'de'
    const wrapper = render([date('jam-1', '2031-02-03', { startTime: '20:30:00' })])

    expect(wrapper.find('h2').text()).toBe('Weitere Termine')
    expect(
      wrapper
        .find('li')
        .findAll('span')
        .map((span) => span.text()),
    ).toEqual(['Mo', '3. Feb. 2031', '20:30'])
  })
})
