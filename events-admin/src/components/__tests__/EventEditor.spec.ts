import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'

import type { checkEvent, ClassificationRun } from '@/api/dataQuality'
import type {
  AdminEvent,
  ArtistRole,
  EventFeatures,
  EventType,
  fetchEvent,
  fetchEventFeatures,
  setEventFeatures,
  setTimetable,
  unpinField,
  updateEvent,
} from '@/api/events'
import { EVENT_FEATURES } from '@/api/events'
import type { Festival, fetchFestivals } from '@/api/festivals'
import type { fetchNames, NamedRow, searchByName } from '@/api/names'
import EventEditor from '@/components/EventEditor.vue'
import { adminEvent } from '@/test/fixtures'

const stored = adminEvent({
  id: 418,
  venueId: 7,
  title: 'Die Nerven',
  eventType: 'OTHER',
  slug: '2026-09-12-badehaus-die-nerven',
  eventDate: '2026-09-12',
  sourceId: 'badehaus:die-nerven',
  pinnedFields: ['title'],
})

const api = vi.hoisted(() => ({
  fetchEvent: vi.fn<typeof fetchEvent>(),
  updateEvent: vi.fn<typeof updateEvent>(),
  unpinField: vi.fn<typeof unpinField>(),
  fetchEventFeatures: vi.fn<typeof fetchEventFeatures>(),
  setEventFeatures: vi.fn<typeof setEventFeatures>(),
  setTimetable: vi.fn<typeof setTimetable>(),
}))

const noFeatures: EventFeatures = { eventId: 418, features: [], uncertain: [], pinned: false }

vi.mock('@/api/events', async (original) => ({
  ...(await original<typeof import('@/api/events')>()),
  ...api,
}))

const quality = vi.hoisted(() => ({ checkEvent: vi.fn<typeof checkEvent>() }))

vi.mock('@/api/dataQuality', async (original) => ({
  ...(await original<typeof import('@/api/dataQuality')>()),
  ...quality,
}))

const known: Record<'artists' | 'promoters', NamedRow[]> = {
  artists: [
    { id: 3, name: 'Die Nerven', slug: 'die-nerven' },
    { id: 12, name: 'The Adicts', slug: 'the-adicts' },
  ],
  promoters: [
    { id: 9, name: 'Badehaus', slug: 'badehaus' },
    { id: 7, name: '36 Concerts', slug: '36-concerts' },
  ],
}

const names = vi.hoisted(() => ({
  fetchNames: vi.fn<typeof fetchNames>(),
  searchByName: vi.fn<typeof searchByName>(),
}))

vi.mock('@/api/names', async (original) => ({
  ...(await original<typeof import('@/api/names')>()),
  ...names,
}))

function festival(id: number, name: string, firstDay: string, lastDay = firstDay): Festival {
  return {
    id,
    name,
    slug: `festival-${id}`,
    url: 'https://festival.example/',
    firstDay,
    lastDay,
    noticeDe: 'De.',
    noticeEn: 'En.',
    matchTerms: [],
    createdAt: null,
    updatedAt: null,
    eventCount: 0,
  }
}

const festivalApi = vi.hoisted(() => ({ fetchFestivals: vi.fn<typeof fetchFestivals>() }))

vi.mock('@/api/festivals', async (original) => ({
  ...(await original<typeof import('@/api/festivals')>()),
  ...festivalApi,
}))

/** The event is on 2026-09-12: the week holds it, the one-day festival is a day later. */
const FESTIVALS = [
  festival(1, 'Berlin Music Week', '2026-09-08', '2026-09-13'),
  festival(2, 'Late Fest', '2026-09-13'),
  festival(3, 'Opening Night', '2026-09-12'),
]

async function mountEditor(
  event: AdminEvent = stored,
  features: EventFeatures = noFeatures,
  festivals: Festival[] | Error = FESTIVALS,
) {
  if (festivals instanceof Error) festivalApi.fetchFestivals.mockRejectedValue(festivals)
  else festivalApi.fetchFestivals.mockResolvedValue(festivals)
  names.fetchNames.mockImplementation(
    async (kind, ids) =>
      new Map(ids.map((id) => [id, known[kind].find((row) => row.id === id) ?? null])),
  )
  names.searchByName.mockImplementation(async (kind, term) => {
    const rows = known[kind].filter((row) => row.name.toLowerCase().includes(term.toLowerCase()))
    return { rows, total: rows.length }
  })
  api.fetchEvent.mockResolvedValue(event)
  api.fetchEventFeatures.mockResolvedValue(features)
  const wrapper = mount(EventEditor, {
    props: { eventId: 418 },
    attachTo: document.body,
    global: { stubs: { RouterLink: RouterLinkStub } },
  })
  await flushPromises()
  return wrapper
}

const body = () => document.body

/** Types [term] into the picker [id] and waits out its debounce. */
async function search(id: string, term: string) {
  const input = body().querySelector<HTMLInputElement>(`input#${id}`)!
  input.value = term
  input.dispatchEvent(new Event('input'))
  await flushPromises()
  await new Promise((resolve) => setTimeout(resolve, 300))
  await flushPromises()
}

function click(label: string) {
  const button = body().querySelector<HTMLButtonElement>(`button[aria-label="${label}"]`)
  if (!button) throw new Error(`No button "${label}"`)
  button.click()
}

async function submit() {
  body().querySelector('form')!.dispatchEvent(new Event('submit'))
  await flushPromises()
}

afterEach(() => {
  document.body.innerHTML = ''
  vi.clearAllMocks()
  vi.useRealTimers()
})

/** A night at 23:00 CET with one timed act and one untimed one. */
const night: AdminEvent = {
  ...stored,
  eventDate: '2026-11-07',
  startTime: '23:00:00',
  artists: [
    {
      artistId: 3,
      role: 'DJ',
      billingOrder: 0,
      stage: 'Upper Deck',
      setStart: '2026-11-07T22:00:00Z',
      setEnd: '2026-11-08T01:00:00Z',
      slot: null,
      slotJoin: null,
    },
    {
      artistId: 12,
      role: 'DJ',
      billingOrder: 1,
      stage: 'Upper Deck',
      setStart: null,
      setEnd: null,
      slot: null,
      slotJoin: null,
    },
  ],
}

function timeInput(testId: 'set-start' | 'set-end', row: number): HTMLInputElement {
  return body().querySelectorAll<HTMLInputElement>(`input[data-testid="${testId}"]`)[row]!
}

async function type(input: HTMLInputElement, value: string) {
  input.value = value
  input.dispatchEvent(new Event('input'))
  await flushPromises()
}

function stageInput(row: number): HTMLInputElement {
  return body().querySelectorAll<HTMLInputElement>('input[data-testid="stage"]')[row]!
}

function savedStages(): (string | null | undefined)[] {
  const [, request] = api.updateEvent.mock.calls[0]!
  return request.artists!.map((artist) => artist.stage)
}

describe('EventEditor stage', () => {
  it('sends a typed stage trimmed', async () => {
    api.updateEvent.mockResolvedValue(night)
    await mountEditor(night)

    await type(stageInput(1), '  Lower Deck ')
    await submit()

    expect(savedStages()).toEqual(['Upper Deck', 'Lower Deck'])
  })

  it('sends a cleared stage as null', async () => {
    api.updateEvent.mockResolvedValue(night)
    await mountEditor(night)

    await type(stageInput(0), '')
    await submit()

    expect(savedStages()).toEqual([null, 'Upper Deck'])
  })

  it('sends an untouched stage as stored, so the lineup is not pinned', async () => {
    const spaced: AdminEvent = {
      ...night,
      artists: night.artists.map((artist) => ({ ...artist, stage: 'Upper Deck ' })),
    }
    api.updateEvent.mockResolvedValue(spaced)
    await mountEditor(spaced)

    expect(stageInput(0).value).toBe('Upper Deck ')
    await submit()

    expect(savedStages()).toEqual(['Upper Deck ', 'Upper Deck '])
  })
})

function b2bSelect(row: number): HTMLSelectElement {
  return body().querySelectorAll<HTMLSelectElement>('select[data-testid="b2b"]')[row]!
}

/** Chooses the option labelled [label] in [select]. */
async function choose(select: HTMLSelectElement, label: string) {
  const option = [...select.options].find((candidate) => candidate.text === label)
  if (!option) throw new Error(`No option "${label}"`)
  select.selectedIndex = option.index
  select.dispatchEvent(new Event('change'))
  await flushPromises()
}

function savedLineup() {
  const [, request] = api.updateEvent.mock.calls[0]!
  return request.artists!
}

describe('EventEditor b2b', () => {
  it('pairs two acts into one slot (#6080)', async () => {
    api.updateEvent.mockResolvedValue(night)
    await mountEditor(night)

    expect(b2bSelect(0).selectedOptions[0]!.text).toBe('Solo')
    await choose(b2bSelect(0), 'b2b 1')
    await choose(b2bSelect(1), 'b2b 1')
    await submit()

    expect(savedLineup().map((artist) => artist.slot)).toEqual([1, 1])
  })

  it('unpairs an act with an explicit null, and leaves the untouched one out', async () => {
    const paired: AdminEvent = {
      ...night,
      artists: night.artists.map((artist) => ({ ...artist, slot: 1 })),
    }
    api.updateEvent.mockResolvedValue(night)
    await mountEditor(paired)

    expect(b2bSelect(1).selectedOptions[0]!.text).toBe('b2b 1')
    await choose(b2bSelect(1), 'Solo')
    await submit()

    expect(savedLineup()[0]).not.toHaveProperty('slot')
    expect(savedLineup()[1]).toHaveProperty('slot', null)
  })

  it('sends no slot when the pairing is untouched, so the lineup is not pinned', async () => {
    const paired: AdminEvent = {
      ...night,
      artists: night.artists.map((artist) => ({ ...artist, slot: 1 })),
    }
    api.updateEvent.mockResolvedValue(paired)
    await mountEditor(paired)

    await submit()

    savedLineup().forEach((artist) => expect(artist).not.toHaveProperty('slot'))
  })
})

describe('EventEditor timetable', () => {
  it('shows the stored set times as Berlin clock times', async () => {
    await mountEditor(night)

    expect(timeInput('set-start', 0).value).toBe('23:00')
    expect(timeInput('set-end', 0).value).toBe('02:00')
    expect(timeInput('set-start', 1).value).toBe('')
  })

  it('saves a changed time after the event, and shows the answer of the timetable PUT', async () => {
    api.updateEvent.mockResolvedValue(night)
    const timed = { ...night, pinnedFields: ['lineup'] }
    api.setTimetable.mockResolvedValue(timed)
    const wrapper = await mountEditor(night)

    await type(timeInput('set-start', 1), '02:00')
    await submit()

    expect(api.updateEvent).toHaveBeenCalledOnce()
    expect(api.setTimetable).toHaveBeenCalledWith(418, [
      { artistId: 3, start: '23:00', end: '02:00' },
      { artistId: 12, start: '02:00', end: null },
    ])
    expect(api.updateEvent.mock.invocationCallOrder[0]).toBeLessThan(
      api.setTimetable.mock.invocationCallOrder[0]!,
    )
    expect(wrapper.emitted('saved')).toEqual([[timed]])
  })

  it('does not send an untouched timetable', async () => {
    api.updateEvent.mockResolvedValue(night)
    await mountEditor(night)

    await submit()

    expect(api.updateEvent).toHaveBeenCalledOnce()
    expect(api.setTimetable).not.toHaveBeenCalled()
  })

  it('offers no night on a one-night event', async () => {
    await mountEditor(night)

    expect(body().querySelector('[data-testid="set-night"]')).toBeNull()
  })

  it('reads the night of a stored set from its start, and sends a set on a later night with its day', async () => {
    // Sat 2026-12-26 23:00 to Mon: the Sunday-night set ran Mon 01:00–04:00 CET.
    const weekender: AdminEvent = {
      ...night,
      eventDate: '2026-12-26',
      endDate: '2026-12-28',
      artists: [
        { ...night.artists[0]!, setStart: '2026-12-28T00:00:00Z', setEnd: '2026-12-28T03:00:00Z' },
        { ...night.artists[1]! },
      ],
    }
    api.updateEvent.mockResolvedValue(weekender)
    api.setTimetable.mockResolvedValue(weekender)
    await mountEditor(weekender)

    const nights = body().querySelectorAll<HTMLSelectElement>('select[data-testid="set-night"]')
    expect([...nights[0]!.options].map((option) => option.text)).toEqual([
      'Sat 2026-12-26',
      'Sun 2026-12-27',
      'Mon 2026-12-28',
    ])
    expect(nights[0]!.selectedIndex).toBe(1)
    expect(timeInput('set-start', 0).value).toBe('01:00')

    nights[1]!.selectedIndex = 1
    nights[1]!.dispatchEvent(new Event('change'))
    await type(timeInput('set-start', 1), '04:00')
    await submit()

    expect(api.setTimetable).toHaveBeenCalledWith(418, [
      { artistId: 3, day: 1, start: '01:00', end: '04:00' },
      { artistId: 12, day: 1, start: '04:00', end: null },
    ])
  })

  it('sends a timetable whose only change is the night', async () => {
    const weekender: AdminEvent = { ...night, endDate: '2026-11-08' }
    api.updateEvent.mockResolvedValue(weekender)
    api.setTimetable.mockResolvedValue(weekender)
    await mountEditor(weekender)

    const select = body().querySelector<HTMLSelectElement>('select[data-testid="set-night"]')!
    select.selectedIndex = 1
    select.dispatchEvent(new Event('change'))
    await submit()

    expect(api.setTimetable).toHaveBeenCalledWith(418, [
      { artistId: 3, day: 1, start: '23:00', end: '02:00' },
    ])
  })

  it('refuses an end without a start before writing anything', async () => {
    await mountEditor(night)

    await type(timeInput('set-end', 1), '04:00')
    await submit()

    expect(api.updateEvent).not.toHaveBeenCalled()
    expect(api.setTimetable).not.toHaveBeenCalled()
    expect(body().querySelector('[role="alert"]')!.textContent).toContain(
      'The Adicts: a set with an end needs a start.',
    )
  })
})

describe('EventEditor', () => {
  it('saves the edited type and genre over the stored event', async () => {
    api.updateEvent.mockResolvedValue({ ...stored, eventType: 'CONCERT', genre: 'Punk' })
    const wrapper = await mountEditor()

    const select = body().querySelector<HTMLSelectElement>('select[name="eventType"]')!
    select.value = 'CONCERT'
    select.dispatchEvent(new Event('change'))
    const genre = body().querySelector<HTMLInputElement>('input[name="genre"]')!
    genre.value = 'Punk'
    genre.dispatchEvent(new Event('input'))
    // The Input component passes its value up from a watcher, one tick later.
    await flushPromises()
    body().querySelector('form')!.dispatchEvent(new Event('submit'))
    await flushPromises()

    expect(api.updateEvent).toHaveBeenCalledOnce()
    const [id, request] = api.updateEvent.mock.calls[0]!
    expect(id).toBe(418)
    expect(request).toMatchObject({ title: 'Die Nerven', eventType: 'CONCERT', genre: 'Punk' })
    expect(wrapper.emitted('saved')).toHaveLength(1)
  })

  it('shows where a moved show went only on a moved status, and saves a changed destination', async () => {
    api.updateEvent.mockResolvedValue({ ...stored, status: 'RELOCATED', relocatedTo: 'Huxleys' })
    await mountEditor()
    expect(body().querySelector('input[name="relocatedTo"]')).toBeNull()

    const status = body().querySelector<HTMLSelectElement>('select[name="status"]')!
    status.value = 'RELOCATED'
    status.dispatchEvent(new Event('change'))
    await flushPromises()
    const destination = body().querySelector<HTMLInputElement>('input[name="relocatedTo"]')!
    destination.value = 'Huxleys'
    destination.dispatchEvent(new Event('input'))
    await flushPromises()
    body().querySelector('form')!.dispatchEvent(new Event('submit'))
    await flushPromises()

    const [, request] = api.updateEvent.mock.calls[0]!
    expect(request).toMatchObject({ status: 'RELOCATED', relocatedTo: 'Huxleys' })
    // The date was not touched, so the body leaves it out and the stored one stays.
    expect(request).not.toHaveProperty('relocatedOn')
  })

  it('shows the stored spoken languages, and saves a changed set in the stored order (#6707)', async () => {
    api.updateEvent.mockResolvedValue({ ...stored, spokenLanguages: ['de', 'ru'] })
    await mountEditor({ ...stored, spokenLanguages: ['ru'] })
    const russian = body().querySelector<HTMLInputElement>('input#edit-spoken-ru')!
    const german = body().querySelector<HTMLInputElement>('input#edit-spoken-de')!
    expect(russian.checked).toBe(true)
    expect(german.checked).toBe(false)
    expect(german.closest('label')!.textContent).toContain('German')

    german.click()
    await submit()

    const [, request] = api.updateEvent.mock.calls[0]!
    expect(request.spokenLanguages).toEqual(['de', 'ru'])
  })

  it('leaves untouched spoken languages out, so the importer keeps them', async () => {
    api.updateEvent.mockResolvedValue(stored)
    await mountEditor({ ...stored, spokenLanguages: ['en'] })

    await submit()

    const [, request] = api.updateEvent.mock.calls[0]!
    expect(request).not.toHaveProperty('spokenLanguages')
  })

  it('offers every type but the primary as an extra, and saves a changed set in the stored order (#6753)', async () => {
    api.updateEvent.mockResolvedValue({
      ...stored,
      eventType: 'SHOW',
      extraEventTypes: ['PARTY', 'COMEDY'],
    })
    await mountEditor({ ...stored, eventType: 'SHOW', extraEventTypes: ['COMEDY'] })
    expect(body().querySelector('input#edit-extra-type-SHOW')).toBeNull()
    const comedy = body().querySelector<HTMLInputElement>('input#edit-extra-type-COMEDY')!
    const party = body().querySelector<HTMLInputElement>('input#edit-extra-type-PARTY')!
    expect(comedy.checked).toBe(true)
    expect(party.checked).toBe(false)

    party.click()
    await submit()

    const [, request] = api.updateEvent.mock.calls[0]!
    expect(request.extraEventTypes).toEqual(['PARTY', 'COMEDY'])
  })

  it('leaves untouched extra types out, also when the primary type becomes one of them', async () => {
    api.updateEvent.mockResolvedValue(stored)
    await mountEditor({ ...stored, eventType: 'SHOW', extraEventTypes: ['COMEDY'] })
    const select = body().querySelector<HTMLSelectElement>('select[name="eventType"]')!
    select.value = 'COMEDY'
    select.dispatchEvent(new Event('change'))
    await flushPromises()

    await submit()

    const [, request] = api.updateEvent.mock.calls[0]!
    expect(request.eventType).toBe('COMEDY')
    expect(request).not.toHaveProperty('extraEventTypes')
  })

  it('unpins a field and reads the pins back', async () => {
    api.unpinField.mockResolvedValue(undefined)
    await mountEditor()
    api.fetchEvent.mockResolvedValue({ ...stored, pinnedFields: [] })

    body().querySelector<HTMLButtonElement>('button[aria-label="Unpin title"]')!.click()
    await flushPromises()

    expect(api.unpinField).toHaveBeenCalledWith(418, 'title')
    expect(api.fetchEvent).toHaveBeenCalledTimes(2)
    expect(body().textContent).toContain('None.')
  })

  describe('subtitle and description', () => {
    const described: AdminEvent = {
      ...stored,
      subtitle: 'Wüst Tour 2026',
      description: 'Noise rock from Stuttgart.\n',
    }

    /** Types [value] into the field [name], an input or a textarea. */
    async function type(name: string, value: string) {
      const field = body().querySelector<HTMLInputElement | HTMLTextAreaElement>(
        `[name="${name}"]`,
      )!
      field.value = value
      field.dispatchEvent(new Event('input'))
      await flushPromises()
    }

    it('shows the stored subtitle and description', async () => {
      await mountEditor(described)

      expect(body().querySelector<HTMLInputElement>('input[name="subtitle"]')!.value).toBe(
        'Wüst Tour 2026',
      )
      expect(body().querySelector<HTMLTextAreaElement>('textarea[name="description"]')!.value).toBe(
        'Noise rock from Stuttgart.\n',
      )
    })

    it('saves a set subtitle and description in the PUT body', async () => {
      api.updateEvent.mockResolvedValue(described)
      await mountEditor()

      await type('subtitle', 'Wüst Tour 2026')
      await type('description', 'Ein Abend mit Die Nerven aus Stuttgart.')
      await submit()

      expect(api.updateEvent.mock.calls[0]![1]).toMatchObject({
        title: 'Die Nerven',
        subtitle: 'Wüst Tour 2026',
        description: 'Ein Abend mit Die Nerven aus Stuttgart.',
      })
    })

    it('saves a cleared subtitle and description as null', async () => {
      api.updateEvent.mockResolvedValue(stored)
      await mountEditor(described)

      await type('subtitle', '')
      await type('description', '  ')
      await submit()

      expect(api.updateEvent.mock.calls[0]![1]).toMatchObject({
        subtitle: null,
        description: null,
      })
    })

    it('sends an untouched subtitle and description back as they were read', async () => {
      api.updateEvent.mockResolvedValue(described)
      await mountEditor(described)

      await submit()

      expect(api.updateEvent.mock.calls[0]![1]).toMatchObject({
        subtitle: 'Wüst Tour 2026',
        description: 'Noise rock from Stuttgart.\n',
      })
    })

    it('tells the operator to write the description in their own words', async () => {
      await mountEditor()

      expect(body().querySelector('#edit-description-hint')!.textContent).toContain(
        'your own words',
      )
    })
  })

  describe('lineup and promoters', () => {
    const booked: AdminEvent = {
      ...stored,
      artists: [
        {
          artistId: 3,
          role: 'HEADLINER',
          billingOrder: 0,
          stage: null,
          setStart: null,
          setEnd: null,
          slot: null,
          slotJoin: null,
        },
      ],
      promoterIds: [9],
    }

    it('shows the names of the stored lineup and promoters', async () => {
      await mountEditor(booked)

      const rows = [...body().querySelectorAll('[data-testid="lineup-row"]')]
      expect(rows.map((row) => row.textContent)).toEqual([expect.stringContaining('Die Nerven')])
      expect(body().querySelector('[data-testid="promoter-row"]')!.textContent).toContain(
        'Badehaus',
      )
    })

    it('saves an added artist, a changed role and a swapped promoter in the PUT body', async () => {
      api.updateEvent.mockResolvedValue(booked)
      await mountEditor(booked)

      await search('add-artist', 'adicts')
      expect(names.searchByName).toHaveBeenCalledWith('artists', 'adicts')
      click('Add The Adicts')
      await flushPromises()
      const role = body().querySelector<HTMLSelectElement>(
        'select[aria-label="Role of Die Nerven"]',
      )!
      role.value = 'DJ'
      role.dispatchEvent(new Event('change'))
      click('Remove Badehaus')
      await search('add-promoter', '36')
      click('Add 36 Concerts')
      await flushPromises()
      await submit()

      const [, request] = api.updateEvent.mock.calls[0]!
      expect(request.artists).toEqual([
        { artistId: 3, role: 'DJ', billingOrder: 0, stage: null },
        { artistId: 12, role: 'SUPPORT', billingOrder: 1, stage: null },
      ])
      expect(request.promoterIds).toEqual([7])
    })

    it('saves a removed artist as an empty lineup, and adds the first act as the headliner', async () => {
      // The answer carries what was saved, and the editor shows it.
      api.updateEvent.mockImplementation(async (_id, request) => ({
        ...booked,
        artists: request.artists!.map((act) => ({
          ...act,
          role: act.role!,
          billingOrder: act.billingOrder!,
          stage: act.stage ?? null,
          setStart: null,
          setEnd: null,
          slot: null,
          slotJoin: null,
        })),
        promoterIds: request.promoterIds!,
      }))
      await mountEditor(booked)

      click('Remove Die Nerven')
      await flushPromises()
      expect(body().textContent).toContain('No artists.')
      await submit()
      expect(api.updateEvent.mock.calls[0]![1].artists).toEqual([])

      await search('add-artist', 'adicts')
      click('Add The Adicts')
      await submit()
      expect(api.updateEvent.mock.calls[1]![1].artists).toEqual([
        { artistId: 12, role: 'HEADLINER', billingOrder: 0, stage: null },
      ])
    })

    async function selectType(eventType: EventType) {
      const select = body().querySelector<HTMLSelectElement>('select[name="eventType"]')!
      select.value = eventType
      select.dispatchEvent(new Event('change'))
      await flushPromises()
    }

    async function add(name: string) {
      await search('add-artist', name)
      click(`Add ${name}`)
      await flushPromises()
    }

    async function savedRoles() {
      await submit()
      return api.updateEvent.mock.calls[0]![1].artists!.map((artist) => artist.role)
    }

    it.each<[EventType, ArtistRole[]]>([
      ['PARTY', ['DJ', 'DJ']],
      ['CONCERT', ['HEADLINER', 'SUPPORT']],
    ])('gives two acts added at a stored %s the roles %j', async (eventType, roles) => {
      api.updateEvent.mockResolvedValue(stored)
      await mountEditor({ ...stored, eventType })

      await add('Die Nerven')
      await add('The Adicts')

      expect(await savedRoles()).toEqual(roles)
    })

    it('reads the selected type when an act is added, and keeps the roles on a later change', async () => {
      api.updateEvent.mockResolvedValue(stored)
      await mountEditor({ ...stored, eventType: 'CONCERT' })

      await add('Die Nerven')
      await selectType('PARTY')
      await add('The Adicts')
      await selectType('CONCERT')

      expect(await savedRoles()).toEqual(['HEADLINER', 'DJ'])
    })

    it('offers an artist already on the bill as added, not twice', async () => {
      await mountEditor(booked)

      await search('add-artist', 'nerven')

      const button = body().querySelector<HTMLButtonElement>('button[aria-label="Add Die Nerven"]')!
      expect(button.disabled).toBe(true)
      expect(button.textContent).toContain('Added')
    })

    it('says so when no name matches', async () => {
      await mountEditor(booked)

      await search('add-promoter', 'Bellmer')

      expect(body().textContent).toContain('No promoters match “Bellmer”.')
    })
  })
  describe('kind of night', () => {
    const party: EventFeatures = {
      eventId: 418,
      features: [{ feature: 'queer', phrase: 'Queer party' }],
      uncertain: [{ feature: 'flinta-only', phrase: '…A night with FLINTA* DJs.' }],
      pinned: false,
    }

    function checkbox(slug: string) {
      return body().querySelector<HTMLInputElement>(`input#edit-feature-${slug}`)!
    }

    /** Clicks the box of [slug], then lets the model update before the next click reads it. */
    async function toggle(slug: string) {
      checkbox(slug).click()
      await flushPromises()
    }

    it('ticks the stored features and shows an uncertain cue next to its feature', async () => {
      await mountEditor(stored, party)

      expect(body().querySelectorAll('[data-testid="feature-row"]')).toHaveLength(
        EVENT_FEATURES.length,
      )
      expect(checkbox('queer').checked).toBe(true)
      expect(checkbox('flinta-only').checked).toBe(false)
      const cue = body().querySelector('[data-testid="feature-cue"]')!
      expect(cue.closest('[data-testid="feature-row"]')!.textContent).toContain('FLINTA* only')
      expect(cue.textContent).toContain('…A night with FLINTA* DJs.')
    })

    it('saves a changed set through the features route, before the event', async () => {
      api.setEventFeatures.mockResolvedValue({
        ...party,
        features: [{ feature: 'flinta-only', phrase: 'set by hand' }],
        uncertain: [],
        pinned: true,
      })
      api.updateEvent.mockResolvedValue({ ...stored, pinnedFields: ['title', 'features'] })
      await mountEditor(stored, party)

      await toggle('open-end')
      await toggle('flinta-only')
      await toggle('queer')
      await submit()

      expect(api.setEventFeatures).toHaveBeenCalledExactlyOnceWith(418, ['flinta-only', 'open-end'])
      expect(api.setEventFeatures.mock.invocationCallOrder[0]).toBeLessThan(
        api.updateEvent.mock.invocationCallOrder[0]!,
      )
      expect(body().querySelector('[data-testid="feature-cue"]')).toBeNull()
      expect(body().querySelector('button[aria-label="Unpin features"]')).not.toBeNull()
    })

    it('does not call the features route when the set is unchanged', async () => {
      api.updateEvent.mockResolvedValue(stored)
      await mountEditor(stored, party)

      // Off and on again: the same set.
      await toggle('queer')
      await toggle('queer')
      await submit()

      expect(api.updateEvent).toHaveBeenCalledOnce()
      expect(api.setEventFeatures).not.toHaveBeenCalled()
    })

    it('keeps the editor usable when the features cannot be read', async () => {
      api.updateEvent.mockResolvedValue(stored)
      names.fetchNames.mockResolvedValue(new Map())
      api.fetchEvent.mockResolvedValue(stored)
      api.fetchEventFeatures.mockRejectedValue(
        new Error('GET /api/admin/events/418/features: HTTP 404'),
      )
      mount(EventEditor, { props: { eventId: 418 }, attachTo: document.body })
      await flushPromises()

      expect(body().textContent).toContain('HTTP 404')
      expect(body().querySelectorAll('[data-testid="feature-row"]')).toHaveLength(0)
      await submit()
      expect(api.updateEvent).toHaveBeenCalledOnce()
      expect(api.setEventFeatures).not.toHaveBeenCalled()
    })
  })

  describe('Check with AI', () => {
    const run = (overrides: Partial<ClassificationRun>): ClassificationRun => ({
      candidates: 1,
      checked: 0,
      unchanged: 0,
      failed: 0,
      overCap: 0,
      overBudget: 0,
      suggested: {},
      rejected: 0,
      notJson: 0,
      ...overrides,
    })

    const buttonNamed = (label: string) =>
      [...body().querySelectorAll<HTMLButtonElement>('button')].find(
        (b) => b.textContent?.trim() === label,
      )

    async function check(answer: ClassificationRun | Error) {
      if (answer instanceof Error) quality.checkEvent.mockRejectedValue(answer)
      else quality.checkEvent.mockResolvedValue(answer)
      const wrapper = await mountEditor()
      buttonNamed('Check with AI')!.click()
      await flushPromises()
      expect(quality.checkEvent).not.toHaveBeenCalled()
      expect(body().querySelector('[data-testid="check-confirm"]')?.textContent).toContain(
        'token budget',
      )
      buttonNamed('Check')!.click()
      await flushPromises()
      return wrapper
    }

    const outcome = () => body().querySelector('[data-testid="check-outcome"]')?.textContent

    it.each([
      [
        'checked, with suggestions',
        run({ checked: 1, suggested: { startTime: 1, eventType: 1 } }),
        'Checked. New suggestions for: startTime, eventType.',
      ],
      ['checked, without', run({ checked: 1 }), 'Checked. No field differs from the stored value.'],
      ['unchanged', run({ unchanged: 1 }), 'Skipped: the title, subtitle and description'],
      ['failed', run({ failed: 1 }), 'The model gave no answer.'],
      ['overBudget', run({ overBudget: 1 }), 'Not sent: the month’s token budget is spent.'],
    ])('confirms, checks the event without force and reports %s', async (_, answer, text) => {
      const wrapper = await check(answer)

      expect(quality.checkEvent).toHaveBeenCalledExactlyOnceWith(418)
      expect(outcome()).toContain(text)
      expect(wrapper.getComponent(RouterLinkStub).props('to')).toBe('/suggestions')
      expect(api.updateEvent).not.toHaveBeenCalled()
    })

    it('Cancel calls nothing', async () => {
      await mountEditor()
      buttonNamed('Check with AI')!.click()
      await flushPromises()
      buttonNamed('Cancel')!.click()
      await flushPromises()

      expect(quality.checkEvent).not.toHaveBeenCalled()
      expect(body().querySelector('[data-testid="check-confirm"]')).toBeNull()
      expect(outcome()).toBeUndefined()
    })

    it('shows the message of a 409', async () => {
      const message =
        'POST /api/admin/data-quality/check/event/418: HTTP 409: The event-classification check is off'
      await check(new Error(message))

      expect(body().querySelector('[role="alert"]')?.textContent).toBe(message)
      expect(outcome()).toBeUndefined()
    })

    it('closes the editor from the Suggested fixes link', async () => {
      const wrapper = await check(run({ checked: 1 }))

      await wrapper.getComponent(RouterLinkStub).trigger('click')

      expect(wrapper.emitted('close')).toHaveLength(1)
    })
  })
})

describe('EventEditor festival (#3273)', () => {
  const options = () =>
    [...body().querySelectorAll<HTMLOptionElement>('select[name="festivalId"] option')].map(
      (option) => option.textContent!.trim(),
    )

  async function choose(label: string) {
    const select = body().querySelector<HTMLSelectElement>('select[name="festivalId"]')!
    const option = [...select.options].find((candidate) => candidate.textContent!.trim() === label)!
    select.value = option.value
    option.selected = true
    select.dispatchEvent(new Event('change'))
    await flushPromises()
  }

  it('offers none and only the festivals whose days include the event date', async () => {
    await mountEditor()
    expect(options()).toEqual(['None', 'Berlin Music Week', 'Opening Night'])
  })

  it('keeps offering a stored festival whose days no longer include the date', async () => {
    await mountEditor({ ...stored, festivalId: 2 })
    expect(options()).toEqual(['None', 'Berlin Music Week', 'Opening Night', 'Late Fest'])
    expect(body().querySelector<HTMLSelectElement>('select[name="festivalId"]')!.value).not.toBe('')
  })

  it('sends the chosen festival, and null to clear it', async () => {
    api.updateEvent.mockImplementation(async (_, request) => ({
      ...stored,
      festivalId: request.festivalId ?? null,
    }))
    await mountEditor()

    await choose('Opening Night')
    await submit()
    expect(api.updateEvent.mock.calls[0]![1].festivalId).toBe(3)

    await choose('None')
    await submit()
    expect(api.updateEvent.mock.calls[1]![1]).toHaveProperty('festivalId', null)
  })

  it('leaves the festival out of the body when the festivals did not load, so the link stays', async () => {
    api.updateEvent.mockResolvedValue(stored)
    await mountEditor({ ...stored, festivalId: 1 }, noFeatures, new Error('HTTP 500'))

    expect(body().querySelector('select[name="festivalId"]')).toBeNull()
    expect(body().textContent).toContain('HTTP 500')
    await submit()
    expect(api.updateEvent.mock.calls[0]![1]).not.toHaveProperty('festivalId')
  })
})

describe('EventEditor "Our pick until" (#3064)', () => {
  const pickInput = () => body().querySelector<HTMLInputElement>('input[name="featuredUntil"]')!

  async function typePick(value: string) {
    pickInput().value = value
    pickInput().dispatchEvent(new Event('input'))
    await flushPromises()
  }

  it('shows a stored pick as Berlin time', async () => {
    await mountEditor({ ...stored, featuredUntil: '2026-09-12T21:59:30Z' })
    expect(pickInput().value).toBe('2026-09-12T23:59')
  })

  it('sends a set pick as the instant of the Berlin time', async () => {
    api.updateEvent.mockImplementation(async (_, request) => ({
      ...stored,
      featuredUntil: request.featuredUntil ?? null,
    }))
    await mountEditor()

    await typePick('2026-09-13T04:00')
    await submit()

    expect(api.updateEvent.mock.calls[0]![1]).toHaveProperty(
      'featuredUntil',
      '2026-09-13T02:00:00.000Z',
    )
    expect(pickInput().value).toBe('2026-09-13T04:00')
  })

  it('sends null when the field is cleared, by the button or by hand', async () => {
    api.updateEvent.mockResolvedValue({ ...stored, featuredUntil: null })
    const picked = { ...stored, featuredUntil: '2026-09-12T21:59:30Z' }

    await mountEditor(picked)
    click('Clear the pick')
    await flushPromises()
    await submit()
    expect(api.updateEvent.mock.calls[0]![1]).toHaveProperty('featuredUntil', null)

    document.body.innerHTML = ''
    await mountEditor(picked)
    await typePick('')
    await submit()
    expect(api.updateEvent.mock.calls[1]![1]).toHaveProperty('featuredUntil', null)
  })

  it('leaves an untouched pick out of the body, so the stored instant keeps its seconds', async () => {
    api.updateEvent.mockResolvedValue(stored)
    await mountEditor({ ...stored, featuredUntil: '2026-09-12T21:59:30Z' })

    await submit()
    expect(api.updateEvent.mock.calls[0]![1]).not.toHaveProperty('featuredUntil')
  })

  it('leaves an event with no pick out of the body when the field stays empty', async () => {
    api.updateEvent.mockResolvedValue(stored)
    await mountEditor()

    expect(pickInput().value).toBe('')
    await submit()
    expect(api.updateEvent.mock.calls[0]![1]).not.toHaveProperty('featuredUntil')
  })

  it('sends a pick whose time passed a minute ago as it was typed', async () => {
    // The input keeps only the minute, so a real clock can push the gap past two minutes.
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-10-15T18:00:30Z'))
    const aMinuteAgo = new Date(Date.now() - 60_000)
    api.updateEvent.mockResolvedValue(stored)
    await mountEditor()

    const local = new Intl.DateTimeFormat('sv-SE', {
      dateStyle: 'short',
      timeStyle: 'short',
      timeZone: 'Europe/Berlin',
    })
      .format(aMinuteAgo)
      .replace(' ', 'T')
    await typePick(local)
    await submit()

    const sent = api.updateEvent.mock.calls[0]![1].featuredUntil!
    expect(Date.parse(sent)).toBeLessThan(Date.now())
    expect(Date.now() - Date.parse(sent)).toBeLessThan(2 * 60_000)
  })
})
