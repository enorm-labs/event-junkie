/**
 * The aggregate counts the BFF writes (#482, #6196): clicks per ticket shop and month, and the
 * counts with no event per day. No row holds a visitor. Typed from the generated schema.
 */
import { type Answer, getJson } from '@/api/http'

export type ShopClicks = Answer<'ShopClicksResponse'>
export type DailyCount = Answer<'DailyCountResponse'>

/** The kinds of `counters.daily`, labelled as the operator reads them. */
export const DAILY_KIND_LABELS: Record<string, string> = {
  SEARCH_NO_RESULT: 'Searches with no result',
  SHARE: 'Shares',
  ADD_TO_CALENDAR: 'Added to a calendar',
  CALENDAR_SUBSCRIBE: 'Calendar subscriptions',
  LISTEN_LINK: 'Listen links',
}

export function fetchShopClicks(fetchFn: typeof fetch = fetch): Promise<ShopClicks[]> {
  return getJson<ShopClicks[]>('/api/admin/counters/shops', fetchFn)
}

/** The last [days] days, today included. The BFF keeps 90. */
export function fetchDailyCounts(days = 30, fetchFn: typeof fetch = fetch): Promise<DailyCount[]> {
  return getJson<DailyCount[]>(`/api/admin/counters/daily?days=${days}`, fetchFn)
}
