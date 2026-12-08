import type { operations } from '@/api/schema'

export type OutboundLink = operations['outbound']['parameters']['query']['link']
export type CountedFeature = operations['feature']['parameters']['query']['feature']

/**
 * Counts a click on an event's ticket or source link (#482). A beacon, so the link itself stays a
 * plain link to the shop and a blocked or failed count changes nothing for the visitor. The request
 * carries the event and which link, nothing about the visitor; the server reads the shop from its
 * own copy of the link.
 */
export function countOutbound(slug: string, link: OutboundLink): void {
  beacon(`/api/events/${encodeURIComponent(slug)}/outbound?link=${link}`)
}

/** Counts one use of a feature the request log cannot see (#6196): a share, a calendar entry, a listen link. */
export function countFeature(feature: CountedFeature): void {
  beacon(`/api/counters/features?feature=${feature}`)
}

function beacon(url: string): void {
  try {
    navigator.sendBeacon?.(url)
  } catch {
    // A beacon refused by the browser is a count lost, never an error the visitor sees.
  }
}
