import type { EventSearchParams } from '@/composables/useEvents'
import { thisWeekend } from '@/lib/dateRanges'

/**
 * The topic pages under `/berlin/` (#6994): one fixed filter each, with a title and text of its own,
 * so a search for "Techno in Berlin" has a page to find. A filtered `/events` URL names `/events` as
 * its canonical on purpose (`updateSeoTags`), so it can never be that page.
 *
 * A new topic needs enough events all year, or it is a thin page. It also needs its path in the
 * router, `INDEXABLE_PATHS`, `STATIC_PAGE_KEYS` and `docker/nginx.conf`; the specs fail until all agree.
 */
interface Topic {
  /** The key of its title, description and footer label: `pageTitle`, `pageDescription`, `topic`. */
  key: string
  /** Read when the page opens, so the weekend is this one and not the one of the first visit. */
  filters: () => EventSearchParams
}

export const TOPICS = {
  'this-weekend': { key: 'berlinThisWeekend', filters: thisWeekend },
  concerts: { key: 'berlinConcerts', filters: () => ({ eventType: ['CONCERT'] }) },
  parties: { key: 'berlinParties', filters: () => ({ eventType: ['PARTY'] }) },
  comedy: { key: 'berlinComedy', filters: () => ({ eventType: ['COMEDY'] }) },
  techno: { key: 'berlinTechno', filters: () => ({ genre: ['techno'] }) },
  house: { key: 'berlinHouse', filters: () => ({ genre: ['house'] }) },
  'hip-hop': { key: 'berlinHipHop', filters: () => ({ genre: ['hip-hop'] }) },
  indie: { key: 'berlinIndie', filters: () => ({ genre: ['indie'] }) },
  jazz: { key: 'berlinJazz', filters: () => ({ genre: ['jazz'] }) },
  free: { key: 'berlinFree', filters: () => ({ free: true }) },
  'open-stages': { key: 'berlinOpenStages', filters: () => ({ feature: ['open-stage'] }) },
} as const satisfies Record<string, Topic>

export type TopicSlug = keyof typeof TOPICS

/** Every topic, in the order the footer lists them. */
export const TOPIC_SLUGS = Object.keys(TOPICS) as TopicSlug[]

/** The locale-relative path of a topic's page. */
export function topicPath(slug: TopicSlug): string {
  return `/berlin/${slug}`
}
