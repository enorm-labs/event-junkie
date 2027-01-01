import type { EventDetail } from '@/api/types'

/** The page the line-up came from when it is not the venue's, with its host: the page and the saved timetable credit it (ADR-036). */
export function lineupCredit(event: EventDetail): { url: string; host: string } | null {
  const url = event.lineupSourceUrl
  if (!url || !event.lineup?.length) return null
  try {
    return { url, host: new URL(url).host }
  } catch {
    return null
  }
}
