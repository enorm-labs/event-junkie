import { describe, expect, it, vi } from 'vitest'

import { type AdminEvent, emptyNewEventForm } from '@/api/events'
import {
  actsByFloor,
  applyChanges,
  approveDraft,
  draftChanges,
  formFromDraft,
  groupByNight,
  type InstagramDraft,
  switchVenueOff,
} from '@/api/instagramDrafts'
import { adminEvent, json } from '@/test/fixtures'

function draftedEvent(overrides: Partial<AdminEvent> = {}): AdminEvent {
  return adminEvent({
    id: 8426,
    venueId: 7,
    title: 'Self. Control.',
    eventType: 'PARTY',
    slug: '2026-10-17-rso-self-control',
    eventDate: '2026-10-17',
    startTime: '23:00:00',
    sourceUrl: 'https://www.instagram.com/p/a/',
    sourceId: 'manual:rso-berlin:2026-10-17-self-control',
    genre: 'Techno',
    priceBoxOffice: 15,
    artists: [
      {
        artistId: 3,
        role: 'DJ',
        billingOrder: 0,
        stage: null,
        setStart: null,
        setEnd: null,
        slot: null,
        slotJoin: null,
      },
    ],
    ...overrides,
  })
}

function draft(overrides: Partial<InstagramDraft> = {}): InstagramDraft {
  return {
    id: 1,
    venueId: 7,
    venueSlug: 'rso-berlin',
    venueName: 'RSO.Berlin',
    mediaId: '18356757751169892',
    permalink: 'https://www.instagram.com/p/DecMBi9gqGk/',
    postedAt: '2026-10-13T16:00:12Z',
    caption: 'We team up with space.trax for XTRUDE next Saturday, October 17th',
    flyerText: null,
    eventDate: '2026-10-17',
    startTime: '23:00:00',
    doorsTime: '22:00:00',
    title: 'XTRUDE',
    acts: ['space.trax'],
    actStages: [null],
    pricePresale: 15,
    priceBoxOffice: null,
    evidence: 'next Saturday, October 17th',
    confidence: 0.9,
    status: 'PENDING',
    eventId: null,
    createdAt: '2026-10-15T04:30:00Z',
    ...overrides,
  }
}

describe('groupByNight', () => {
  it('puts the drafts of one venue and date together, in the order they came', () => {
    const nights = groupByNight([
      draft({ id: 1 }),
      draft({ id: 2, mediaId: 'b' }),
      draft({ id: 3, eventDate: '2026-10-24' }),
      draft({ id: 4, venueId: 8, venueName: 'Prisma' }),
    ])

    expect(nights.map((n) => n.drafts.map((d) => d.id))).toEqual([[1, 2], [3], [4]])
    expect(nights[2]!.venueName).toBe('Prisma')
  })
})

describe('actsByFloor', () => {
  it('groups the acts by floor, in the order the post names them', () => {
    const acts = ['Beka', 'Marty McFly', 'Oaky', 'Danny D.']

    expect(actsByFloor({ acts, actStages: ['Barfloor', 'Keller', 'Barfloor', null] })).toBe(
      'Barfloor: Beka, Oaky · Keller: Marty McFly · Danny D.',
    )
  })

  it('lists the acts alone when no floor is known, or the importer sends none', () => {
    const acts = ['Beka', 'Oaky']

    expect(actsByFloor({ acts, actStages: [null, null] })).toBe('Beka, Oaky')
    expect(actsByFloor({ acts } as InstagramDraft)).toBe('Beka, Oaky')
  })
})

describe('formFromDraft', () => {
  it('fills venue, title, date, start, prices and the post as the source URL', () => {
    const form = formFromDraft(draft(), emptyNewEventForm())

    expect(form).toMatchObject({
      venueId: 7,
      title: 'XTRUDE',
      eventDate: '2026-10-17',
      startTime: '23:00',
      doorsTime: '22:00',
      pricePresale: '15.00',
      priceBoxOffice: '',
      sourceUrl: 'https://www.instagram.com/p/DecMBi9gqGk/',
      eventType: 'CONCERT',
    })
  })
})

describe('draftChanges and applyChanges', () => {
  it('lists each field a later post names with another value, the newest post first', () => {
    const drafts = [
      draft({
        id: 2,
        startTime: null,
        doorsTime: '23:00:00',
        pricePresale: null,
        priceBoxOffice: 15,
      }),
      draft({
        id: 1,
        startTime: '22:00:00',
        doorsTime: '22:00:00',
        pricePresale: 12,
        priceBoxOffice: null,
      }),
    ]

    const changes = draftChanges(draftedEvent(), drafts)

    expect(changes).toEqual([
      { field: 'doorsTime', label: 'Doors', from: null, to: '23:00' },
      { field: 'startTime', label: 'Start', from: '23:00', to: '22:00' },
      { field: 'pricePresale', label: 'Presale', from: null, to: '12.00' },
    ])
  })

  it('writes only the changed fields and sends everything else back as read', () => {
    const event = draftedEvent()
    const request = applyChanges(event, [
      { field: 'doorsTime', label: 'Doors', from: null, to: '23:00' },
      { field: 'pricePresale', label: 'Presale', from: null, to: '12.00' },
    ])

    expect(request.doorsTime).toBe('23:00')
    expect(request.pricePresale).toBe(12)
    expect(request.startTime).toBe('23:00:00')
    expect(request.genre).toBe('Techno')
    expect(request.artists).toEqual(
      event.artists.map(
        ({ setStart: _start, setEnd: _end, slot: _slot, slotJoin: _join, ...act }) => act,
      ),
    )
  })
})

describe('approveDraft and switchVenueOff', () => {
  it('posts the event id, and a refusal throws with the importer’s detail', async () => {
    const fetchFn = vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(json({ status: 'APPROVED', drafts: 2 }))
    await approveDraft(1, 4711, fetchFn)
    expect(fetchFn).toHaveBeenCalledWith(
      '/api/admin/instagram-drafts/1/approve',
      expect.objectContaining({ method: 'POST', body: '{"eventId":4711}' }),
    )

    fetchFn.mockResolvedValueOnce(json({ detail: 'Instagram draft 1 is judged already' }, 409))
    await expect(approveDraft(1, 4711, fetchFn)).rejects.toThrow(
      'HTTP 409 — Instagram draft 1 is judged already',
    )
  })

  it('returns how many drafts a switch-off deleted', async () => {
    const fetchFn = vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(json({ slug: 'rso-berlin', draftsDeleted: 3 }))

    await expect(switchVenueOff('rso-berlin', fetchFn)).resolves.toBe(3)
    expect(fetchFn).toHaveBeenCalledWith(
      '/api/admin/instagram/venues/rso-berlin',
      expect.objectContaining({ method: 'DELETE' }),
    )
  })
})
