import { computed } from 'vue'
import { languageFilterApplies } from '@/lib/spokenLanguages'
import { useQueryParams } from './useListQuery'
import type { EventDateRange, EventFilterValues } from './useEvents'

/**
 * Reads and writes the event filters that live in the URL query, so any view showing the filter
 * bar is shareable and survives back/forward. The bar itself and the views that consume the
 * result both call this — the URL is the single source of truth, so no state is passed between
 * them.
 */
export function useEventFilters() {
  const { queryString, queryList, applyFilters } = useQueryParams()

  const filters = computed<EventFilterValues>(() => {
    const eventTypes = queryList('eventType')
    const families = queryList('family')
    const genres = queryList('genre')
    const districts = queryList('district')
    const venues = queryList('venue')
    const venueTypes = queryList('venueType')
    const sizeClasses = queryList('sizeClass')
    const timesOfDay = queryList('timeOfDay')
    const features = queryList('feature')
    const access = queryList('access')
    // Any other value is dropped rather than sent, so a stale link shows every event (#7490).
    const wheelchair = queryString('wheelchair')
    // Sent only while the bar offers it, so a hidden control never narrows the list (#2524).
    const languages = languageFilterApplies(eventTypes) ? queryList('language') : []
    return {
      q: queryString('q') || undefined,
      eventType: eventTypes.length ? eventTypes : undefined,
      venue: venues.length ? venues : undefined,
      district: districts.length ? districts : undefined,
      venueType: venueTypes.length ? venueTypes : undefined,
      sizeClass: sizeClasses.length ? sizeClasses : undefined,
      genre: genres.length ? genres : undefined,
      family: families.length ? families : undefined,
      minPrice: queryString('minPrice') ? Number(queryString('minPrice')) : undefined,
      maxPrice: queryString('maxPrice') ? Number(queryString('maxPrice')) : undefined,
      excludeSoldOut: queryString('excludeSoldOut') === 'true' || undefined,
      free: queryString('free') === 'true' || undefined,
      timeOfDay: timesOfDay.length ? timesOfDay : undefined,
      language: languages.length ? languages : undefined,
      feature: features.length ? features : undefined,
      wheelchair: wheelchair === 'full' || wheelchair === 'partial' ? wheelchair : undefined,
      access: access.length ? access : undefined,
      festival: queryString('festival') || undefined,
    }
  })

  /**
   * The date range, returned separately from {@link filters} so only views that own their dates
   * can opt into it. The calendar derives `from`/`to` from its visible window and must never
   * merge these in; the events list spreads both.
   */
  const dateRange = computed<EventDateRange>(() => ({
    from: queryString('from') || undefined,
    to: queryString('to') || undefined,
  }))

  return { queryString, queryList, filters, dateRange, applyFilters }
}
