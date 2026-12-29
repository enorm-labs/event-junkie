import type { RsvpStatus } from '@/api/account'
import type { EventSummary, VenueSummary } from '@/api/types'
import { distanceKm, type Position } from '@/lib/geo'

/** One marker on a `VenueMap`: a venue, where it is, and what the marker says about it. */
export interface MapPin {
  slug: string
  latitude: number
  longitude: number
  /** The marker's accessible name, which also is its tooltip. */
  label: string
  /** The venue's name, shown beside the marker while it is selected. */
  name?: string
  /**
   * Short visible text inside the marker, such as an event count. An empty string keeps the
   * badge's size without text; no badge at all makes the marker a dot.
   */
  badge?: string
  /** Something is on there now: the marker pulses. The label must say so too. */
  live?: boolean
  /** Outside the chosen radius: drawn faintly rather than removed, so the map keeps its context. */
  dimmed?: boolean
  /** A venue drawn with nothing in the range, because a link asked for it: muted, never live. */
  quiet?: boolean
  /** What this pin adds to a group's badge, such as its event count; 1 when absent. */
  weight?: number
  /** A second line under the name in a group's list, such as an event count or a district. */
  note?: string
  /** The visitor's plan for an event there: the marker carries its icon, and the label must say so too. */
  rsvp?: RsvpStatus
}

/** The plan a marker shows for several events or pins: Going over Interested. */
export function strongestRsvp(
  statuses: readonly (RsvpStatus | undefined)[],
): RsvpStatus | undefined {
  if (statuses.includes('going')) return 'going'
  return statuses.includes('interested') ? 'interested' : undefined
}

/**
 * Where an event happens: its venue, or the house a relocated show moved to. A moved-to house carries only what the event's
 * `movedTo` names, so it is not a whole `VenueSummary`.
 */
export type Place = Pick<VenueSummary, 'slug' | 'name' | 'address' | 'latitude' | 'longitude'> & {
  city?: string
}

/** A venue together with the events it has in the requested range. */
export interface VenueEvents {
  venue: Place
  events: EventSummary[]
}

/** A venue's coordinate, or null when it has none: such a venue cannot be pinned. */
export function venuePosition(
  venue: Pick<VenueSummary, 'latitude' | 'longitude'> | undefined,
): { latitude: number; longitude: number } | null {
  const latitude = venue?.latitude
  const longitude = venue?.longitude
  if (latitude == null || longitude == null) return null
  return { latitude, longitude }
}

/**
 * Where an event happens, as a venue: the house a relocated show moved to when we list it, else
 * its own venue. Undefined for a relocated show whose new house we do not list, because its own
 * venue is the wrong place to send anyone.
 */
export function eventPlace(
  event: Pick<EventSummary, 'status' | 'venue' | 'movedTo'>,
): Place | undefined {
  if (event.status !== 'RELOCATED') return event.venue
  const movedTo = event.movedTo
  if (!movedTo?.venueSlug) return undefined
  return {
    slug: movedTo.venueSlug,
    name: movedTo.venueName,
    address: movedTo.address,
    city: movedTo.city ?? undefined,
    latitude: movedTo.latitude,
    longitude: movedTo.longitude,
  }
}

/**
 * Groups events by where they happen ([eventPlace]), keeping only venues that can be pinned. The busiest venue comes first,
 * then by name, so the order is stable between two loads of the same data.
 */
export function groupByVenue(events: readonly EventSummary[]): VenueEvents[] {
  const groups = new Map<string, VenueEvents>()
  for (const event of events) {
    const venue = eventPlace(event)
    if (!venue?.slug || !venuePosition(venue)) continue
    const group = groups.get(venue.slug)
    if (group) group.events.push(event)
    else groups.set(venue.slug, { venue, events: [event] })
  }
  return [...groups.values()].sort(
    (a, b) =>
      b.events.length - a.events.length || (a.venue.name ?? '').localeCompare(b.venue.name ?? ''),
  )
}

/**
 * Pins that would overlap on screen, as groups of indexes: each group starts at the first free
 * point and takes every free point within `radius` of it. Seeding in input order keeps the groups
 * stable, and the view's order (the busiest venue first) picks the seeds.
 */
export function overlapGroups(
  points: readonly { x: number; y: number }[],
  radius: number,
): number[][] {
  const taken = new Set<number>()
  const groups: number[][] = []
  points.forEach((seed, i) => {
    if (taken.has(i)) return
    const group = [i]
    taken.add(i)
    points.forEach((point, j) => {
      if (taken.has(j) || Math.hypot(point.x - seed.x, point.y - seed.y) > radius) return
      group.push(j)
      taken.add(j)
    })
    groups.push(group)
  })
  return groups
}

/**
 * The box the map opens on: one pin in twenty left out at each edge of each axis, so one venue in
 * Oranienburg does not shrink the whole city to the middle third. Fewer than twenty pins are all
 * framed. The pins outside stay on the map, a zoom out away.
 */
export function coreBounds(
  points: readonly Position[],
): [[number, number], [number, number]] | null {
  if (!points.length) return null
  const trim = Math.floor(points.length / 20)
  const lngs = points.map((point) => point.longitude).sort((a, b) => a - b)
  const lats = points.map((point) => point.latitude).sort((a, b) => a - b)
  const last = points.length - 1 - trim
  const at = (values: number[], index: number) => values[index] ?? 0
  return [
    [at(lngs, trim), at(lats, trim)],
    [at(lngs, last), at(lats, last)],
  ]
}

/** A pin for a venue, or null when the venue has no coordinate. */
export function venuePin(
  venue: Place,
  label: string,
  badge?: string,
  extra: Pick<MapPin, 'live' | 'dimmed' | 'quiet' | 'weight' | 'note' | 'rsvp'> = {},
): MapPin | null {
  const position = venuePosition(venue)
  if (!venue.slug || !position) return null
  return { slug: venue.slug, ...position, name: venue.name ?? undefined, label, badge, ...extra }
}

/** The maps' own query keys. Not filters: the list link and the API never see them. */
export const MAP_KEYS = ['radius', 'focus'] as const

/** The radii "near" offers, in kilometres: a walk, a short ride, across a district. */
export const RADII = [1, 2, 5] as const
const DEFAULT_RADIUS = 2

/** The `radius` query value when it is one of `RADII`, otherwise the default. */
export function radiusFromQuery(value: string): number {
  const radius = Number(value)
  return (RADII as readonly number[]).includes(radius) ? radius : DEFAULT_RADIUS
}

/** The query value for a chosen radius; the default carries no parameter, so the URL stays clean. */
export function radiusQuery(radius: number): string | undefined {
  return radius === DEFAULT_RADIUS ? undefined : String(radius)
}

/**
 * The items within `radiusKm` of `origin`, nearest first. An item whose venue has no coordinate
 * drops out; the view counts those itself.
 */
export function nearby<T extends { venue: Place }>(
  items: readonly T[],
  origin: Position,
  radiusKm: number,
): (T & { distanceKm: number })[] {
  return items
    .flatMap((item) => {
      const position = venuePosition(item.venue)
      if (!position) return []
      const distance = distanceKm(origin, position)
      return distance <= radiusKm ? [{ ...item, distanceKm: distance }] : []
    })
    .sort((a, b) => a.distanceKm - b.distanceKm)
}
