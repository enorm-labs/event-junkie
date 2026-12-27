import { failOnError, type Answer } from '@/api/http'

/** An event's best-known act, by ListenBrainz listeners (#7491). A hint for the picks, never public. */
export type EventTopAct = Answer<'EventTopAct'>

/** The widest range the importer answers for. */
export const TOP_ACT_DAYS = 120

/** The best-known act per event id from [from] to [to] (`yyyy-MM-dd`). Events with no count are absent. */
export async function fetchTopActs(
  from: string,
  to: string,
  fetchFn: typeof fetch = fetch,
): Promise<Map<number, EventTopAct>> {
  const params = new URLSearchParams({ from, to })
  const response = await fetchFn(`/api/admin/artist-popularity/events?${params}`, {
    headers: { Accept: 'application/json' },
  })
  await failOnError(response, 'GET /api/admin/artist-popularity/events')
  const acts = (await response.json()) as EventTopAct[]
  return new Map(acts.map((act) => [act.eventId, act]))
}

/** `Efdemin · 17,797 listeners`. */
export function describeTopAct(act: EventTopAct): string {
  return `${act.artistName} · ${act.listeners.toLocaleString('en')} listeners`
}
