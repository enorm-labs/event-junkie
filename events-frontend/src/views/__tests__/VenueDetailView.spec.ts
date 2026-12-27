import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h } from 'vue'
import type { VenueDetail } from '@/api/types'
import { i18n } from '@/i18n'
import ReportProblem from '@/components/ReportProblem.vue'
import { venueDetail } from '@/test/fixtures'

const { getMock } = vi.hoisted(() => ({ getMock: vi.fn<(path: string) => Promise<unknown>>() }))

vi.mock('@/api/client', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/client')>()),
  api: { GET: getMock },
  unwrap: (promise: Promise<unknown>) => promise,
}))

const { default: VenueDetailView } = await import('@/views/VenueDetailView.vue')

const Page = defineComponent({ render: () => h('p') })

const kater = venueDetail({
  slug: 'kater',
  name: 'Kater Blau',
  address: 'Holzmarktstr. 25',
  postalCode: '10243',
  city: 'Berlin',
  district: 'friedrichshain',
  latitude: 52.5118,
  longitude: 13.4253,
  websiteUrl: 'https://katerblau.de',
  venueTypes: ['club', 'open-air'],
  capacity: 1700,
})

let wrapper: VueWrapper | undefined

afterEach(() => {
  wrapper?.unmount()
  wrapper = undefined
  getMock.mockReset()
  i18n.global.locale.value = 'en'
})

async function mountVenue(venue: VenueDetail, locale: 'en' | 'de' = 'en') {
  i18n.global.locale.value = locale
  getMock.mockImplementation((path: string) =>
    Promise.resolve(path === '/api/venues/{slug}' ? venue : { content: [] }),
  )
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/:locale(en|de)/venues/:slug', component: VenueDetailView },
      { path: '/:locale(en|de)/:rest(.*)', component: Page },
    ],
  })
  await router.push(`/${locale}/venues/${venue.slug}`)
  wrapper = mount(VenueDetailView, { global: { plugins: [router] } })
  await flushPromises()
  return wrapper
}

describe('VenueDetailView', () => {
  it('opens the facts table with a Type row, one pill per type linking to the venues list', async () => {
    const view = await mountVenue(kater)

    const rows = view.findAll('[data-testid="venue-facets"] dl > div')
    expect(rows[0]?.find('dt').text()).toBe('Type')
    const pills = rows[0]?.findAll('dd a') ?? []
    expect(pills.map((pill) => pill.text())).toEqual(['Club', 'Open air'])
    expect(pills.map((pill) => pill.attributes('href'))).toEqual([
      '/en/venues?type=club',
      '/en/venues?type=open-air',
    ])
  })

  it('lists the capacity as the last row of the table, as plain text', async () => {
    const view = await mountVenue(kater)

    const rows = view.findAll('[data-testid="venue-facets"] dl > div')
    const last = rows[rows.length - 1]!
    expect(last.get('dt').text()).toBe('Capacity')
    expect(last.get('dd').text()).toBe('~1,700 people')
    expect(last.findAll('a')).toHaveLength(0)
  })

  it('shows the capacity row on a venue with no other facts', async () => {
    const view = await mountVenue({ ...kater, venueTypes: [] })

    expect(view.findAll('[data-testid="venue-facets"] dt').map((dt) => dt.text())).toEqual([
      'Access',
      'Capacity',
    ])
  })

  it('says it has no access information when the venue carries no access tag', async () => {
    const view = await mountVenue({ ...kater, characterTags: [] })

    expect(view.get('[data-testid="venue-access"] dd').text()).toBe('No access information yet')
  })

  it('shows the access tags apart from the features, each linking to its filter', async () => {
    const source = 'https://kater.example/access'
    const view = await mountVenue({
      ...kater,
      characterTags: [
        { tag: 'lift', sourceUrl: source },
        { tag: 'queer', sourceUrl: source },
        { tag: 'partly-wheelchair-accessible', sourceUrl: source },
      ],
    })

    const access = view.get('[data-testid="venue-access"] dd')
    expect(access.findAll('a').map((a) => [a.text(), a.attributes('href')])).toEqual([
      ['Partly wheelchair accessible', '/en/venues?wheelchair=partial'],
      ['Lift', '/en/venues?character=lift'],
    ])
    expect(view.get('[data-testid="venue-facets"]').text()).toContain('Queer')
    expect(access.text()).not.toContain('Queer')
  })

  it('shows "not wheelchair accessible" as a fact, not a filter link', async () => {
    const view = await mountVenue({
      ...kater,
      characterTags: [{ tag: 'not-wheelchair-accessible', sourceUrl: 'https://kater.example/' }],
    })

    const access = view.get('[data-testid="venue-access"] dd')
    expect(access.text()).toBe('Not wheelchair accessible')
    expect(access.findAll('a')).toHaveLength(0)
  })

  it('reads the address as street and district, with the map links on their own line', async () => {
    const view = await mountVenue(kater)

    expect(view.get('[data-testid="venue-address"]').text()).toBe(
      'Holzmarktstr. 25 · Friedrichshain',
    )
    expect(view.get('[data-testid="venue-map-links"]').text().replace(/\s+/g, ' ')).toBe(
      'On the map · Directions (opens a maps app or site outside Event Junkie)',
    )
    expect(view.get('[data-testid="venue-map-link"]').attributes('href')).toBe(
      '/en/map?focus=kater',
    )
  })

  it('links the address line to a route in a maps app', async () => {
    const view = await mountVenue(kater)

    expect(view.get('[data-testid="venue-directions-link"]').attributes('href')).toBe(
      'https://www.openstreetmap.org/directions?to=52.5118,13.4253',
    )
  })

  it('lists the nearest stations under the address', async () => {
    const view = await mountVenue({
      ...kater,
      nearbyStops: [{ name: 'S Jannowitzbrücke', lines: ['S3', 'S5', 'U8'], walkingMetres: 460 }],
    })

    expect(view.get('[data-testid="nearby-stops"]').text()).toBe(
      'S Jannowitzbrücke · S3, S5, U8 · 460 m on foot',
    )
  })

  it('drops the district from the address line when the venue has none', async () => {
    const view = await mountVenue({ ...kater, district: null })

    expect(view.get('[data-testid="venue-address"]').text()).toBe('Holzmarktstr. 25')
  })

  it('offers no map link for a venue without a coordinate', async () => {
    const view = await mountVenue({ ...kater, latitude: null, longitude: null })

    expect(view.find('[data-testid="venue-map-link"]').exists()).toBe(false)
    expect(view.find('[data-testid="venue-directions-link"]').exists()).toBe(false)
    expect(view.text()).toContain('Holzmarktstr. 25 · Friedrichshain')
  })

  it('replaces the empty event list with one line and the programme link for a venue we do not import', async () => {
    const view = await mountVenue({
      ...kater,
      imported: false,
      programmeUrl: 'https://ra.co/clubs/185172',
    })
    const section = view.find('[data-testid="venue-not-imported"]')
    expect(section.text()).toContain("We don't list this venue's events yet.")
    const link = view.find('[data-testid="venue-programme-link"]')
    expect(link.attributes('href')).toBe('https://ra.co/clubs/185172')
    expect(link.text()).toBe('See the programme on Resident Advisor')
    expect(link.attributes('rel')).toBe('noopener noreferrer')
    expect(view.text()).not.toContain('No upcoming nights here yet')
  })

  it('says only the line when such a venue has no programme online', async () => {
    const view = await mountVenue({ ...kater, imported: false, programmeUrl: null })
    expect(view.find('[data-testid="venue-not-imported"]').exists()).toBe(true)
    expect(view.find('[data-testid="venue-programme-link"]').exists()).toBe(false)
  })

  it('says a closed venue closed, and that no more nights come, whether or not we import it', async () => {
    const view = await mountVenue({ ...kater, imported: false, closedOn: '2020-08-30' })
    expect(view.find('[data-testid="venue-closure"]').text()).toBe('Closed for good in August 2020')
    expect(view.find('[data-testid="venue-closed"]').text()).toContain(
      'No more nights here: the venue has closed.',
    )
    expect(view.find('[data-testid="venue-not-imported"]').exists()).toBe(false)
  })

  it('names the last day of a venue that has announced its closure, and keeps its event list', async () => {
    const view = await mountVenue({ ...kater, imported: true, closedOn: '2099-10-31' })
    expect(view.find('[data-testid="venue-closure"]').text()).toBe(
      'Open until Sat, 31 Oct 2099, then closed for good',
    )
    expect(view.find('[data-testid="venue-closed"]').exists()).toBe(false)
    expect(view.text()).toContain('No upcoming nights here yet')
  })

  it('says nothing about a closure for an open venue', async () => {
    const view = await mountVenue({ ...kater, closedOn: null })
    expect(view.find('[data-testid="venue-closure"]').exists()).toBe(false)
  })

  it('keeps the event list for an imported venue', async () => {
    const view = await mountVenue({ ...kater, imported: true })
    expect(view.find('[data-testid="venue-not-imported"]').exists()).toBe(false)
    expect(view.text()).toContain('No upcoming nights here yet')
  })

  it('puts Report a problem in the header row, and no report mail (#2963, #5605)', async () => {
    const view = await mountVenue(kater)

    const report = view.find('header').findComponent(ReportProblem)
    expect(report.props()).toMatchObject({ kind: 'venues', slug: 'kater', title: kater.name })
    expect(view.findAll('a').some((link) => link.attributes('href')?.startsWith('mailto:'))).toBe(
      false,
    )
  })

  it('tags the website link as a referral from this site (#2770)', async () => {
    const view = await mountVenue(kater)

    const website = view.findAll('a').find((link) => link.text() === 'Website')
    expect(website?.attributes('href')).toBe(
      'https://katerblau.de/?utm_source=event-junkie.de&utm_medium=referral',
    )
  })

  describe.each([
    { locale: 'en' as const, website: 'Website' },
    { locale: 'de' as const, website: 'Website' },
  ])('in $locale', ({ locale, website }) => {
    it('links Instagram and Facebook after the website, untagged (#2839)', async () => {
      const view = await mountVenue(
        {
          ...kater,
          instagramUrl: 'https://www.instagram.com/katerblau/',
          facebookUrl: 'https://www.facebook.com/katerblau/',
        },
        locale,
      )

      const links = view.get('a[href^="https://katerblau.de"]').element.parentElement!
      const anchors = [...links.querySelectorAll('a')]
      expect(anchors.map((a) => a.textContent)).toEqual([website, 'Instagram', 'Facebook'])
      expect(anchors.map((a) => a.getAttribute('href'))).toEqual([
        'https://katerblau.de/?utm_source=event-junkie.de&utm_medium=referral',
        'https://www.instagram.com/katerblau/',
        'https://www.facebook.com/katerblau/',
      ])
      expect(anchors.every((a) => a.getAttribute('rel') === 'noopener noreferrer')).toBe(true)
    })

    it('links Instagram alone for a venue with no website and no Facebook page', async () => {
      const view = await mountVenue(
        {
          ...kater,
          websiteUrl: null,
          facebookUrl: null,
          instagramUrl: 'https://www.instagram.com/katerblau/',
        },
        locale,
      )

      const instagram = view.get('a[href="https://www.instagram.com/katerblau/"]')
      expect(instagram.text()).toBe('Instagram')
      expect(instagram.element.parentElement?.querySelectorAll('a')).toHaveLength(1)
      expect(view.findAll('a').some((a) => a.text() === website || a.text() === 'Facebook')).toBe(
        false,
      )
    })
  })
})

describe('VenueDetailView photo call (#4630)', () => {
  const call = (view: VueWrapper) => view.find('[data-testid="venue-photo-call"]')

  it('asks for a photo when the venue has none, linking to the About section in the locale', async () => {
    const view = await mountVenue(kater, 'de')

    expect(call(view).text()).toContain('Von dieser Location gibt es noch kein Foto.')
    expect(call(view).get('a').attributes('href')).toBe('/de/about#help')
  })

  it('does not ask when the venue has a photo', async () => {
    const view = await mountVenue({ ...kater, imageUrl: '/api/images/abc/192.jpg' })

    expect(call(view).exists()).toBe(false)
  })

  it('does not ask on a closed venue', async () => {
    const view = await mountVenue({ ...kater, closedOn: '2020-01-31' })

    expect(call(view).exists()).toBe(false)
  })
})
