import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { afterEach, beforeEach, expect, vi } from 'vitest'
import type { Component } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'

import type { ReviewArtist } from '@/api/artists'
import type { AdminEvent, EventRequest } from '@/api/events'
import type { EventSource } from '@/api/eventSources'
import type { AdminVenue } from '@/api/venues'

/** The slug the admin specs give a name, so two fixtures that differ by name never share one. */
function slugOf(name: string): string {
  return name.toLowerCase().replace(/\W+/g, '-')
}

/** A JSON response as the admin API sends it, for a stubbed `fetch`. */
export function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

/** An event as the admin API answers it, every nullable field null. */
export function adminEvent(overrides: Partial<AdminEvent> = {}): AdminEvent {
  return {
    id: 1,
    venueId: 3,
    title: 'Open Stage',
    subtitle: null,
    description: null,
    eventType: 'CONCERT',
    status: 'SCHEDULED',
    slug: '2026-10-14-open-stage',
    eventDate: '2026-10-14',
    endDate: null,
    endTime: null,
    doorsTime: null,
    startTime: '20:00:00',
    imageUrl: null,
    sourceUrl: null,
    sourceId: 'venue:1',
    ticketUrl: null,
    facebookEventUrl: null,
    genre: null,
    genreTags: [],
    pricePresale: null,
    priceBoxOffice: null,
    priceCurrency: 'EUR',
    priceNote: null,
    soldOut: false,
    free: false,
    artists: [],
    promoterIds: [],
    pinnedFields: [],
    createdAt: null,
    updatedAt: null,
    featuredUntil: null,
    festivalId: null,
    relocatedTo: null,
    relocatedOn: null,
    spokenLanguages: [],
    extraEventTypes: [],
    ...overrides,
  }
}

/**
 * The PUT body that sends [event] back unchanged: no field only an answer carries, no set time,
 * and none of the fields a PUT leaves out to keep the stored value.
 */
export function unchangedRequest(event: AdminEvent): EventRequest {
  const {
    id: _id,
    slug: _slug,
    genreTags: _tags,
    pinnedFields: _pins,
    createdAt: _created,
    updatedAt: _updated,
    endDate: _end,
    endTime: _endTime,
    featuredUntil: _pick,
    festivalId: _festival,
    relocatedTo: _to,
    relocatedOn: _on,
    spokenLanguages: _spoken,
    extraEventTypes: _extras,
    artists,
    ...request
  } = event
  return {
    ...request,
    artists: artists.map(
      ({ setStart: _s, setEnd: _e, slot: _slot, slotJoin: _join, ...act }) => act,
    ),
  }
}

/** A source as the admin API answers it, idle and enabled, every nullable field null. */
export function eventSource(overrides: Partial<EventSource> = {}): EventSource {
  return {
    id: 1,
    venueId: 1,
    slug: 'lido',
    name: 'Lido',
    url: 'https://example.org',
    sourceType: 'LIDO',
    enabled: true,
    importIntervalMinutes: 1440,
    status: 'SUCCESS',
    lastImportAt: null,
    lastSuccessAt: null,
    robotsAllowed: null,
    robotsCheckedAt: null,
    robotsTxtUrl: null,
    descriptionLicence: null,
    imageLicence: null,
    translationLicence: null,
    licenceReviewedAt: null,
    licenceSourceUrl: null,
    licenceNote: null,
    lastEventCount: null,
    lastError: null,
    lastFailureReason: null,
    flaggedAt: null,
    flagReason: null,
    retryCount: 0,
    maxRetries: 3,
    ...overrides,
  }
}

/** A venue as the admin API lists it, open, with no programme family. */
export function adminVenue(overrides: Partial<AdminVenue> = {}): AdminVenue {
  const name = overrides.name ?? 'Venue'
  return { id: 1, name, slug: slugOf(name), closedOn: null, programmeFamilies: [], ...overrides }
}

/** An artist as the review page lists it, its MusicBrainz match still open. */
export function reviewArtist(overrides: Partial<ReviewArtist> = {}): ReviewArtist {
  const name = overrides.name ?? 'Artist'
  return {
    id: 1,
    name,
    slug: slugOf(name),
    musicbrainzId: null,
    musicbrainzMatch: 'AMBIGUOUS',
    ...overrides,
  }
}

/** A `fetch` mock, stubbed in before every test and reset after it. The spec gives it an implementation. */
export function stubFetch() {
  const fetchMock = vi.fn<typeof fetch>()
  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock)
  })
  afterEach(() => {
    vi.unstubAllGlobals()
    fetchMock.mockReset()
  })
  return fetchMock
}

/** Mounts [view] at [path] under a router that knows only [route], once the first load has settled. */
export async function mountRouted(
  view: Component,
  route: string,
  path: string,
  stubs: Record<string, boolean> = {},
) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: route, component: view }],
  })
  await router.push(path)
  await router.isReady()
  const wrapper = mount(view, { attachTo: document.body, global: { plugins: [router], stubs } })
  await flushPromises()
  return { wrapper, router }
}

/** The button labelled [label] inside [wrapper]; fails the test when there is none. */
export function button(wrapper: VueWrapper, label: string) {
  const found = wrapper.find(`button[aria-label="${label}"]`)
  expect(found.exists(), `no button "${label}"`).toBe(true)
  return found
}

/** The button labelled [label] anywhere in the page, a sheet or a dialog included. */
export function bodyButton(label: string) {
  const found = document.body.querySelector<HTMLButtonElement>(`button[aria-label="${label}"]`)
  if (!found) throw new Error(`No button "${label}"`)
  return found
}
