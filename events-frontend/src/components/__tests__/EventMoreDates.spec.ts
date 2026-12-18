import { afterEach, describe, expect, it } from 'vitest'

import { mount, RouterLinkStub } from '@vue/test-utils'
import EventMoreDates from '@/components/EventMoreDates.vue'
import type { SeriesDate } from '@/api/types'
import { i18n } from '@/i18n'

/** The other dates of the same night on the event page (#6931). */

const year = new Date().getFullYear()

function date(slug: string, eventDate: string, extra: Partial<SeriesDate> = {}): SeriesDate {
  return { slug, eventDate, status: 'SCHEDULED', soldOut: false, ...extra }
}

function render(dates: SeriesDate[]) {
  return mount(EventMoreDates, {
    props: { dates },
    global: { plugins: [i18n], stubs: { RouterLink: RouterLinkStub } },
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

  it('reads in German', () => {
    i18n.global.locale.value = 'de'

    expect(
      render([date('jam-1', `${year}-12-20`)])
        .find('h2')
        .text(),
    ).toBe('Weitere Termine')
  })
})
