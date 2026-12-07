import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { EventDetail } from '@/api/types'
import {
  breadcrumbJsonLd,
  eventJsonLd,
  eventEndDate,
  eventPageJsonLd,
  eventStartDate,
  jsonLdText,
  venueJsonLd,
  venuePageJsonLd,
  websiteJsonLd,
} from '@/lib/structuredData'
import { SITE_URL } from '@/lib/seo'
import { artistSummary, eventDetail, lacking, venueDetail, venueSummary } from '@/test/fixtures'

/**
 * Structured data fails silently and only in Google's index: a missing required property means
 * the rich result never appears. These tests are the only feedback loop short of the Rich
 * Results Test.
 */

const event = eventDetail({
  slug: '2026-06-12-lido-test-act',
  title: 'Test Act',
  eventType: 'CONCERT',
  status: 'SCHEDULED',
  eventDate: '2026-06-12',
  startTime: '20:00',
  doorsTime: '19:00',
  description: 'A night of something.',
  imageUrl: 'https://example.test/poster.jpg',
  ticketUrl: 'https://tickets.test/buy',
  pricePresale: 38,
  priceCurrency: 'EUR',
  soldOut: false,
  free: false,
  venue: venueSummary({ slug: 'lido', name: 'Lido', address: 'Cuvrystr. 7', city: 'Berlin' }),
  lineup: [
    {
      artist: artistSummary({ slug: 'test-act', name: 'Test Act' }),
      role: 'HEADLINER',
      billingOrder: 0,
    },
  ],
  promoters: [{ id: 1, slug: 'trinity', name: 'Trinity Music', imageSources: [] }],
})

describe('eventStartDate', () => {
  it('carries the summer offset for a summer date', () => {
    expect(eventStartDate({ ...event, eventDate: '2026-06-12' })).toBe('2026-06-12T20:00:00+02:00')
  })

  it('carries the winter offset for a winter date', () => {
    // The bug a hardcoded offset would ship: every winter event an hour out.
    expect(eventStartDate({ ...event, eventDate: '2026-01-12' })).toBe('2026-01-12T20:00:00+01:00')
  })

  it('falls back to doors when no start time is published', () => {
    expect(eventStartDate({ ...event, startTime: null })).toBe('2026-06-12T19:00:00+02:00')
  })

  it('emits a bare date rather than guessing a time', () => {
    // A wrong start time is the most damaging thing this module could publish; a date-only value is
    // valid ISO 8601.
    expect(eventStartDate({ ...event, startTime: null, doorsTime: null })).toBe('2026-06-12')
  })

  it('is undefined with no date at all', () => {
    expect(eventStartDate(lacking(event, 'eventDate'))).toBeUndefined()
  })
})

describe('eventEndDate', () => {
  it('is the stated end with its offset, the bare day for a run, and absent otherwise (ADR-029)', () => {
    expect(eventEndDate({ ...event, endDate: '2026-06-15', endTime: '10:00:00' })).toBe(
      '2026-06-15T10:00:00+02:00',
    )
    expect(eventEndDate({ ...event, endDate: '2026-07-31', endTime: null })).toBe('2026-07-31')
    expect(eventEndDate({ ...event, endDate: null })).toBeUndefined()
  })
})

describe('eventJsonLd', () => {
  // `offers` is dropped once an event is past, so the fixture needs a fixed clock.
  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-06-01T12:00:00Z'))
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it("carries Google's three required properties", () => {
    const document = eventJsonLd(event, 'en')!

    expect(document.name).toBe('Test Act')
    expect(document.startDate).toBe('2026-06-12T20:00:00+02:00')
    expect(document.location).toMatchObject({
      '@type': 'Place',
      name: 'Lido',
      address: { streetAddress: 'Cuvrystr. 7', addressLocality: 'Berlin', addressCountry: 'DE' },
    })
  })

  it('places a relocated event at the house it moved to, when we list it', () => {
    const document = eventJsonLd(
      {
        ...event,
        status: 'RELOCATED',
        movedTo: {
          venueName: 'Astra Kulturhaus',
          venueSlug: 'astra-kulturhaus',
          eventSlug: null,
          address: 'Revaler Str. 99',
          city: 'Berlin',
        },
      },
      'en',
    )!

    expect(document.location).toMatchObject({
      name: 'Astra Kulturhaus',
      address: { streetAddress: 'Revaler Str. 99', addressLocality: 'Berlin' },
      url: 'https://event-junkie.de/en/venues/astra-kulturhaus',
    })
  })

  it('keeps the old venue of a relocated event whose new house we do not list', () => {
    const document = eventJsonLd(
      { ...event, status: 'RELOCATED', relocatedTo: 'rbb Sendesaal' },
      'en',
    )!

    expect(document.location).toMatchObject({ name: 'Lido' })
  })

  // Partial structured data is rejected outright, and it costs a crawl to discover that.
  const required: [string, EventDetail][] = [
    ['a title', lacking(event, 'title')],
    ['a date', lacking(event, 'eventDate')],
    ['a venue', lacking(event, 'venue')],
    ['a venue name', { ...event, venue: lacking(venueSummary({ slug: 'lido' }), 'name') }],
  ]

  for (const [missing, incomplete] of required) {
    it(`emits nothing without ${missing}`, () => {
      expect(eventJsonLd(incomplete, 'en')).toBeNull()
    })
  }

  it('picks the specific schema.org type where one is accurate', () => {
    expect(eventJsonLd({ ...event, eventType: 'CONCERT' }, 'en')!['@type']).toBe('MusicEvent')
    expect(eventJsonLd({ ...event, eventType: 'SCREENING' }, 'en')!['@type']).toBe('ScreeningEvent')
    expect(eventJsonLd({ ...event, eventType: 'COMEDY' }, 'en')!['@type']).toBe('ComedyEvent')
    // READING has no accurate subtype — TheaterEvent would assert a form we do not know.
    expect(eventJsonLd({ ...event, eventType: 'READING' }, 'en')!['@type']).toBe('Event')
  })

  it('maps the scheduling statuses it can express, and no others', () => {
    expect(eventJsonLd({ ...event, status: 'CANCELLED' }, 'en')!.eventStatus).toBe(
      'https://schema.org/EventCancelled',
    )
    expect(eventJsonLd({ ...event, status: 'POSTPONED' }, 'en')!.eventStatus).toBe(
      'https://schema.org/EventPostponed',
    )
    // RELOCATED has no schema.org counterpart; undefined reads as EventScheduled, which is true.
    expect(eventJsonLd({ ...event, status: 'RELOCATED' }, 'en')!.eventStatus).toBeUndefined()
  })

  it('reports sold out as availability rather than dropping the offer', () => {
    expect(eventJsonLd({ ...event, soldOut: true }, 'en')!.offers).toMatchObject({
      availability: 'https://schema.org/SoldOut',
      price: 38,
    })
  })

  it('prices a free event at zero', () => {
    expect(eventJsonLd({ ...event, free: true, pricePresale: null }, 'en')!.offers).toMatchObject({
      price: 0,
      availability: 'https://schema.org/InStock',
    })
  })

  it('omits offers entirely when no price is known', () => {
    // Inventing a price would contradict the imprint's "alle Angaben ohne Gewähr" machine-readably.
    const priceless = { ...event, pricePresale: null, priceBoxOffice: null, free: false }
    expect(eventJsonLd(priceless, 'en')!.offers).toBeUndefined()
  })

  it('sends buyers to the ticket seller, who holds the authoritative price', () => {
    expect(eventJsonLd(event, 'en')!.offers).toMatchObject({ url: 'https://tickets.test/buy' })
  })

  it('drops offers once the event is past, because the page drops the ticket link', () => {
    // Rule 1: never describe anything the page does not show, and a past event's page shows no
    // "Buy tickets".
    vi.setSystemTime(new Date('2026-06-13T12:00:00Z'))

    const document = eventJsonLd(event, 'en')!
    expect(document.offers).toBeUndefined()
    // The event is still real and still accurately dated — only the offer goes.
    expect(document.name).toBe('Test Act')
    expect(document.startDate).toBe('2026-06-12T20:00:00+02:00')
  })

  it('drops offers for a cancelled event, because the page drops the ticket link (#2916)', () => {
    const document = eventJsonLd({ ...event, status: 'CANCELLED' }, 'en')!
    expect(document.offers).toBeUndefined()
    expect(document.eventStatus).toBe('https://schema.org/EventCancelled')

    expect(eventJsonLd({ ...event, status: 'SCHEDULED' }, 'en')!.offers).toMatchObject({
      '@type': 'Offer',
      price: 38,
    })
  })

  it('describes performers without claiming they are natural persons', () => {
    // §7.3 treats artist names as personal data; of the two types Google accepts for `performer`,
    // only one asserts personhood.
    expect(eventJsonLd(event, 'en')!.performer).toEqual([
      { '@type': 'PerformingGroup', name: 'Test Act' },
    ])
  })

  it('leaves out performers whose lineup came from a page it cannot credit', () => {
    const credited = {
      ...event,
      lineupSourceUrl: 'https://sisy.fan/events/from/25.09.2026/to/28.09.2026',
    }
    expect(eventJsonLd(credited, 'en')!.performer).toBeUndefined()
  })

  it('leaves out performers an enrichment source filled, and keeps them when it filled something else', () => {
    const filledLineup = {
      ...event,
      enrichmentSources: [{ sourceUrl: 'https://puschen.example/a', fields: ['genre', 'lineup'] }],
    }
    const filledGenre = {
      ...event,
      enrichmentSources: [{ sourceUrl: 'https://puschen.example/a', fields: ['genre'] }],
    }
    expect(eventJsonLd(filledLineup, 'en')!.performer).toBeUndefined()
    expect(eventJsonLd(filledGenre, 'en')!.performer).toHaveLength(1)
  })

  it('names promoters as the organizer', () => {
    expect(eventJsonLd(event, 'en')!.organizer).toEqual([
      { '@type': 'Organization', name: 'Trinity Music' },
    ])
  })

  it('points at the canonical URL of the active locale', () => {
    expect(eventJsonLd(event, 'de')!.url).toBe(`${SITE_URL}/de/events/${event.slug}`)
  })

  // A cached image is a path on our origin (ADR-019), and Google fetches `image` with no page to
  // resolve it against.
  it('makes a cached image absolute', () => {
    const cached = { ...event, imageUrl: '/api/images/abc/768.jpg' }

    expect(eventJsonLd(cached, 'en')!.image).toBe(`${SITE_URL}/api/images/abc/768.jpg`)
  })
})

describe('venueJsonLd', () => {
  const venue = venueDetail({
    slug: 'lido',
    name: 'Lido',
    address: 'Cuvrystr. 7',
    postalCode: '10997',
    city: 'Berlin',
    latitude: 52.4977,
    longitude: 13.4437,
    websiteUrl: 'https://lido.test',
  })

  it('describes the venue as a MusicVenue with its full address', () => {
    expect(venueJsonLd(venue, 'en')).toMatchObject({
      '@type': 'MusicVenue',
      name: 'Lido',
      address: { streetAddress: 'Cuvrystr. 7', postalCode: '10997', addressLocality: 'Berlin' },
      geo: { '@type': 'GeoCoordinates', latitude: 52.4977, longitude: 13.4437 },
    })
  })

  it('omits coordinates rather than emitting a partial pair', () => {
    expect(venueJsonLd({ ...venue, longitude: null }, 'en')!.geo).toBeUndefined()
  })

  it('declares the language of the text it serves, not the locale of the page', () => {
    const described = {
      ...venue,
      description: 'A former cinema on the canal.',
      descriptionLanguage: 'en',
      descriptionAlt: 'Ein früheres Kino am Kanal.',
      descriptionAltLanguage: 'de',
    }
    expect(venueJsonLd(described, 'de')).toMatchObject({
      description: 'Ein früheres Kino am Kanal.',
      inLanguage: 'de',
    })
    expect(venueJsonLd(described, 'en')).toMatchObject({
      description: 'A former cinema on the canal.',
      inLanguage: 'en',
    })
  })

  it('shows the text it has when the venue has none in the visitor language', () => {
    const described = { ...venue, description: 'Only English here.', descriptionLanguage: 'en' }
    expect(venueJsonLd(described, 'de')).toMatchObject({
      description: 'Only English here.',
      inLanguage: 'en',
    })
  })
})

describe('breadcrumbJsonLd', () => {
  it('numbers the trail from one and leaves the current page unlinked', () => {
    const document = breadcrumbJsonLd(
      [
        ['Event Junkie', ''],
        ['Events', '/events'],
        ['Test Act', '/events/test'],
      ],
      'en',
    )

    expect(document.itemListElement).toEqual([
      { '@type': 'ListItem', position: 1, name: 'Event Junkie', item: `${SITE_URL}/en` },
      { '@type': 'ListItem', position: 2, name: 'Events', item: `${SITE_URL}/en/events` },
      // The last crumb is the page you are on — Google's guidance is to leave it without a link.
      { '@type': 'ListItem', position: 3, name: 'Test Act', item: undefined },
    ])
  })
})

// The description carries its own language, often not the page's; claiming the locale for a
// German text on /en/ is a misrepresentation.
describe('eventJsonLd inLanguage', () => {
  it('declares the language of the text it emitted', () => {
    const german = { ...event, description: 'Ein Abend mit Aussicht', descriptionLanguage: 'de' }

    expect(eventJsonLd(german, 'en')!.inLanguage).toBe('de')
    expect(eventJsonLd(german, 'de')!.inLanguage).toBe('de')
  })

  it('follows the other-language text when that is the one shown', () => {
    const both = {
      ...event,
      description: 'Ein Abend mit Aussicht',
      descriptionLanguage: 'de',
      descriptionAlt: 'An evening with a view',
      descriptionAltLanguage: 'en',
      descriptionAltOrigin: 'PUBLISHER',
    }

    expect(eventJsonLd(both, 'en')!.description).toBe('An evening with a view')
    expect(eventJsonLd(both, 'en')!.inLanguage).toBe('en')
  })

  it('declares what is said on stage over the text, where the venue states it (ADR-040)', () => {
    const english = {
      ...event,
      description: 'Ein Abend mit Aussicht',
      descriptionLanguage: 'de',
      spokenLanguages: ['en'],
    }
    expect(eventJsonLd(english, 'de')!.inLanguage).toBe('en')

    const bilingual = { ...english, spokenLanguages: ['de', 'en'] }
    expect(eventJsonLd(bilingual, 'de')!.inLanguage).toEqual(['de', 'en'])
  })

  it('claims no language for an unclassified description', () => {
    const unclassified = { ...event, description: 'Doors 19:30', descriptionLanguage: undefined }

    expect(eventJsonLd(unclassified, 'en')!.inLanguage).toBeUndefined()
  })
})

describe('eventJsonLd subtitleLanguage', () => {
  it('declares the subtitles of a screening, and of nothing else', () => {
    const screening = { ...event, eventType: 'SCREENING' as const, subtitleLanguage: 'de' }

    expect(eventJsonLd(screening, 'en')).toMatchObject({
      '@type': 'ScreeningEvent',
      subtitleLanguage: 'de',
    })
    expect(
      eventJsonLd({ ...screening, eventType: 'COMEDY' }, 'en')!.subtitleLanguage,
    ).toBeUndefined()
  })
})

describe('websiteJsonLd', () => {
  it('claims a WebSite and not an Organization', () => {
    // The imprint states a private individual runs this; an Organization claim would contradict it.
    const document = websiteJsonLd('de')
    expect(document['@type']).toBe('WebSite')
    expect(JSON.stringify(document)).not.toContain('Organization')
    expect(document.url).toBe(`${SITE_URL}/de`)
  })
})

describe('the page documents the view and the injector publish', () => {
  const names = (documents: unknown[]) =>
    (
      documents[documents.length - 1] as { itemListElement: { name: string }[] }
    ).itemListElement.map((item) => item.name)

  it('are the event and its trail, the listing named by its page title', () => {
    const documents = eventPageJsonLd(event, 'de')
    expect(documents.map((document) => document['@type'])).toEqual(['MusicEvent', 'BreadcrumbList'])
    expect(names(documents)).toEqual(['Event Junkie', 'Events', 'Test Act'])
  })

  it('are only the trail when the event lacks a required field', () => {
    const documents = eventPageJsonLd(lacking(event, 'eventDate'), 'en')
    expect(documents.map((document) => document['@type'])).toEqual(['BreadcrumbList'])
  })

  it('are nothing until the entity can be named', () => {
    expect(eventPageJsonLd(lacking(event, 'title'), 'en')).toEqual([])
    expect(venuePageJsonLd(lacking(venueDetail({ slug: 'lido' }), 'name'), 'en')).toEqual([])
  })

  it('name the venue listing in the page locale', () => {
    expect(names(venuePageJsonLd(venueDetail({ slug: 'lido', name: 'Lido' }), 'de'))).toEqual([
      'Event Junkie',
      'Locations',
      'Lido',
    ])
  })

  it('serialise one document bare, several as an array, and never close their script', () => {
    expect(JSON.parse(jsonLdText([{ name: 'a' }]))).toEqual({ name: 'a' })
    expect(JSON.parse(jsonLdText([{ name: 'a' }, { name: 'b' }]))).toHaveLength(2)
    expect(jsonLdText([{ name: '</script>' }])).not.toContain('</script>')
  })
})
