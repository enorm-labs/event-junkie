import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter, type Router } from 'vue-router'
import { defineComponent, h, nextTick, ref } from 'vue'

import { ApiError } from '@/api/client'
import ReportProblem from '@/components/ReportProblem.vue'

const { getMock, fetchFollowNotifyMock } = vi.hoisted(() => ({
  getMock: vi.fn<(path: string, init?: unknown) => Promise<unknown>>(),
  fetchFollowNotifyMock: vi.fn<(kind: string, slug: string) => Promise<null>>(),
}))

vi.mock('@/api/client', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/client')>()),
  api: { GET: getMock },
  unwrap: (promise: Promise<unknown>) => promise,
}))

vi.mock('@/api/account', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/account')>()),
  fetchFollowNotify: fetchFollowNotifyMock,
}))

vi.mock('@/composables/useSession', () => ({
  useSession: () => ({
    account: ref({ email: 'visitor@example.de' }),
    ready: () => Promise.resolve(),
  }),
}))

const { default: ArtistDetailView } = await import('@/views/ArtistDetailView.vue')

const Page = defineComponent({ render: () => h('p') })

const SURVIVOR = { slug: 'testbild', name: 'Testbild' }

const SURVIVOR_LINKS = [
  ['websiteUrl', 'https://example.de/'],
  ['spotifyUrl', 'https://open.spotify.com/artist/x'],
] as const

function artistSlugs(): string[] {
  return getMock.mock.calls
    .filter(([path]) => path === '/api/artists/{slug}')
    .map(([, init]) => (init as { params: { path: { slug: string } } }).params.path.slug)
}

let wrapper: VueWrapper | undefined
let router: Router

async function open(path: string) {
  router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/:locale(en|de)/artists/:slug', name: 'artist', component: ArtistDetailView },
      { path: '/:locale(en|de)/:rest(.*)', component: Page },
    ],
  })
  await router.push('/en/events')
  await router.push(path)
  wrapper = mount(ArtistDetailView, { global: { plugins: [router] } })
  await flushPromises()
  await nextTick()
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  fetchFollowNotifyMock.mockResolvedValue(null)
  getMock.mockImplementation((path: string, init?: unknown) => {
    if (path === '/api/events') return Promise.resolve({ content: [] })
    const { slug } = (init as { params: { path: { slug: string } } }).params.path
    return ['testbild', 'dj-testbild'].includes(slug)
      ? Promise.resolve(SURVIVOR)
      : Promise.reject(new ApiError(404, 'not found'))
  })
})

afterEach(() => {
  wrapper?.unmount()
  wrapper = undefined
  vi.clearAllMocks()
})

describe('the artist page on an alias slug', () => {
  it("replaces the route with the artist's own slug, keeping the locale, query and hash", async () => {
    await open('/de/artists/dj-testbild?ref=share#events')

    expect(router.currentRoute.value.fullPath).toBe('/de/artists/testbild?ref=share#events')
    expect(artistSlugs()).toEqual(['dj-testbild', 'testbild'])
  })

  it('leaves no history entry behind, so Back skips the old URL', async () => {
    await open('/en/artists/dj-testbild')

    router.back()
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/en/events')
  })

  it('asks for the follow state and reports the problem under the current slug only', async () => {
    const page = await open('/en/artists/dj-testbild')

    expect(fetchFollowNotifyMock.mock.calls.map(([, slug]) => slug)).toEqual(['testbild'])
    expect(page.findComponent(ReportProblem).props()).toMatchObject({
      kind: 'artists',
      slug: 'testbild',
    })
  })

  it('asks for events by the current slug after the replace', async () => {
    await open('/en/artists/dj-testbild')

    const filters = getMock.mock.calls
      .filter(([path]) => path === '/api/events')
      .map(([, init]) => (init as { params: { query: { artist: string } } }).params.query.artist)
    expect(filters[filters.length - 1]).toBe('testbild')
  })
})

describe('the artist page on any other slug', () => {
  it('stays on the route and loads once when the slug is the artist’s own', async () => {
    await open('/en/artists/testbild')

    expect(router.currentRoute.value.path).toBe('/en/artists/testbild')
    expect(artistSlugs()).toEqual(['testbild'])
  })

  it('stays on the route with the not-found state when the slug is unknown', async () => {
    const page = await open('/en/artists/nope')

    expect(router.currentRoute.value.path).toBe('/en/artists/nope')
    expect(page.text()).toContain('Artist not found')
  })
})

describe('the artist page links', () => {
  it('gives every outbound link an icon beside its label', async () => {
    SURVIVOR_LINKS.forEach(([field, url]) => Object.assign(SURVIVOR, { [field]: url }))
    try {
      const page = await open('/en/artists/testbild')

      const outbound = page.findAll('a[target="_blank"]')
      const spotify = outbound.find((a) => a.text() === 'Spotify')
      expect(spotify?.find('svg').exists()).toBe(true)
      expect(
        outbound
          .find((a) => a.text() === 'Website')
          ?.find('svg')
          .exists(),
      ).toBe(true)
    } finally {
      SURVIVOR_LINKS.forEach(([field]) => Reflect.deleteProperty(SURVIVOR, field))
    }
  })
  it('puts four links or fewer on one line, listening first, after the description', async () => {
    const links = {
      description: 'Testbild ist eine Band aus Berlin.',
      descriptionLanguage: 'de',
      bandcampUrl: 'https://testbild.bandcamp.com/',
      spotifyUrl: 'https://open.spotify.com/artist/x',
      websiteUrl: 'https://example.de/',
      musicbrainzUrl: 'https://musicbrainz.org/artist/x',
    }
    Object.assign(SURVIVOR, links)
    try {
      const page = await open('/en/artists/testbild')

      const lines = page
        .findAll('a[target="_blank"]')
        .map((a) => a.element.closest('p'))
        .filter((line, i, all): line is HTMLParagraphElement => !!line && all.indexOf(line) === i)
        .map((line) => Array.from(line.querySelectorAll('a'), (a) => a.textContent?.trim()))
      expect(lines).toEqual([['Bandcamp', 'Spotify', 'Website', 'MusicBrainz']])

      const description = page.get('p.text-prose').element
      const bandcamp = page.get('a[href="https://testbild.bandcamp.com/"]').element
      expect(description.compareDocumentPosition(bandcamp)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
    } finally {
      Object.keys(links).forEach((field) => Reflect.deleteProperty(SURVIVOR, field))
    }
  })
  it('lists the listening links in the line-up order: Bandcamp, YouTube, Spotify, Deezer, SoundCloud (#7476)', async () => {
    const links = {
      soundcloudUrl: 'https://soundcloud.com/testbild',
      deezerUrl: 'https://www.deezer.com/artist/1',
      spotifyUrl: 'https://open.spotify.com/artist/x',
      youtubeUrl: 'https://www.youtube.com/@testbild',
      bandcampUrl: 'https://testbild.bandcamp.com/',
    }
    Object.assign(SURVIVOR, links)
    try {
      const page = await open('/en/artists/testbild')

      const labels = page.findAll('a[target="_blank"]').map((a) => a.text())
      expect(labels).toEqual(['Bandcamp', 'YouTube', 'Spotify', 'Deezer', 'SoundCloud'])
      expect(page.find('a[href="https://www.deezer.com/artist/1"] svg').exists()).toBe(true)
    } finally {
      Object.keys(links).forEach((field) => Reflect.deleteProperty(SURVIVOR, field))
    }
  })
  it('puts the listening links on a line of their own above four links', async () => {
    const links = {
      bandcampUrl: 'https://testbild.bandcamp.com/',
      spotifyUrl: 'https://open.spotify.com/artist/x',
      websiteUrl: 'https://example.de/',
      instagramUrl: 'https://www.instagram.com/testbild/',
      musicbrainzUrl: 'https://musicbrainz.org/artist/x',
    }
    Object.assign(SURVIVOR, links)
    try {
      const page = await open('/en/artists/testbild')

      const lines = page
        .findAll('a[target="_blank"]')
        .map((a) => a.element.closest('p'))
        .filter((line, i, all): line is HTMLParagraphElement => !!line && all.indexOf(line) === i)
        .map((line) => Array.from(line.querySelectorAll('a'), (a) => a.textContent?.trim()))
      expect(lines).toEqual([
        ['Bandcamp', 'Spotify'],
        ['Website', 'Instagram', 'MusicBrainz'],
      ])
    } finally {
      Object.keys(links).forEach((field) => Reflect.deleteProperty(SURVIVOR, field))
    }
  })
})

describe('the artist lead', () => {
  const lead = {
    description: 'Testbild ist eine Band aus Berlin.',
    descriptionLanguage: 'de',
    descriptionAttribution: 'Wikipedia',
    descriptionLicenceId: 'CC-BY-SA-4.0',
    descriptionSourceUrl: 'https://de.wikipedia.org/wiki/Testbild',
    descriptionAlt: 'Testbild is a band from Berlin.',
    descriptionAltLanguage: 'en',
    descriptionAltAttribution: 'Wikipedia',
    descriptionAltLicenceId: 'CC-BY-SA-4.0',
    descriptionAltSourceUrl: 'https://de.wikipedia.org/wiki/Testbild',
  }

  async function openWith(origin: string) {
    Object.assign(SURVIVOR, lead, { descriptionAltOrigin: origin })
    try {
      return await open('/en/artists/testbild')
    } finally {
      ;[...Object.keys(lead), 'descriptionAltOrigin'].forEach((field) =>
        Reflect.deleteProperty(SURVIVOR, field),
      )
    }
  }

  it('credits a machine-translated lead as a machine translation of the original (#1861)', async () => {
    const page = await openWith('MACHINE')

    expect(page.text()).toContain('Testbild is a band from Berlin.')
    expect(page.text()).toMatch(/Machine translation of\s+Wikipedia/)
  })

  it("credits the other wiki's own lead as text", async () => {
    const page = await openWith('WIKIPEDIA')

    expect(page.text()).toMatch(/Text:\s+Wikipedia/)
    expect(page.text()).not.toContain('Machine translation')
  })
})
