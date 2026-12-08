import type { operations } from '@/api/schema'

export type OutboundLink = operations['outbound']['parameters']['query']['link']

/**
 * Counts a click on an event's ticket or source link (#482). A beacon, so the link itself stays a
 * plain link to the shop and a blocked or failed count changes nothing for the visitor. The request
 * carries the event and which link, nothing about the visitor; the server reads the shop from its
 * own copy of the link.
 */
export function countOutbound(slug: string, link: OutboundLink): void {
  try {
    navigator.sendBeacon?.(`/api/events/${encodeURIComponent(slug)}/outbound?link=${link}`)
  } catch {
    // A beacon refused by the browser is a count lost, never an error the visitor sees.
  }
}
