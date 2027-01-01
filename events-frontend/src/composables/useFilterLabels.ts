import { useI18n } from 'vue-i18n'
import type { EventFilterValues } from './useEvents'
import { activeFamilies, type FilterLists, useFilterLists } from './useFilterLists'
import { useFormat } from './useFormat'
import { districtLabel } from '@/lib/districts'
import { isSizeClass, sizeClassKey } from '@/lib/sizeClasses'

/**
 * The active filters as the labels the filter bar shows, to name a calendar subscription (#2772),
 * a time of night without its hours.
 * Prices and "hide sold out" stay out: they narrow a list without saying what it is. A venue or a
 * style the lists have not loaded yet shows its slug until they do.
 */
export function useFilterLabels(lists: FilterLists = useFilterLists()) {
  const { t } = useI18n()
  const {
    formatEventType,
    formatTimeOfDay,
    formatFamily,
    formatVenueType,
    formatSpokenLanguage,
    formatEventFeature,
    formatVenueCharacter,
  } = useFormat()

  /** [festivals] name the `festival` filter's slug when one of them has it; else the slug stands in. */
  function filterLabels(
    filters: EventFilterValues,
    festivals: { slug?: string; name?: string }[] = [],
  ): string[] {
    const tags = lists.genres.data.value ?? []
    const styles = (filters.genre ?? []).map(
      (slug) => tags.find((tag) => tag.slug === slug)?.name ?? slug,
    )
    const venueList = lists.venues.data.value ?? []
    const venues = (filters.venue ?? []).map(
      (slug) => venueList.find((v) => v.slug === slug)?.name ?? slug,
    )
    const festivalName =
      filters.festival &&
      (festivals.find((f) => f.slug === filters.festival)?.name || filters.festival)
    return [
      festivalName,
      ...(filters.eventType ?? []).map((type) => formatEventType(type)),
      ...(filters.language ?? []).map((code) => formatSpokenLanguage([code])),
      ...(filters.timeOfDay ?? []).map((slot) => formatTimeOfDay(slot).replace(/\s*\(.*\)$/, '')),
      ...(filters.feature ?? []).map((slug) => formatEventFeature(slug)),
      ...activeFamilies(filters.family ?? [], filters.genre ?? [], tags).map((family) =>
        formatFamily(family),
      ),
      ...styles,
      ...venues,
      ...(filters.venueType ?? []).map((type) => formatVenueType(type)),
      ...(filters.sizeClass ?? []).filter(isSizeClass).map((size) => t(sizeClassKey(size))),
      filters.wheelchair === 'full' ? formatVenueCharacter('wheelchair-accessible') : undefined,
      filters.wheelchair === 'partial' ? t('events.filters.wheelchairPartial') : undefined,
      ...(filters.access ?? []).map((slug) => formatVenueCharacter(slug)),
      ...(filters.district ?? []).map((district) => districtLabel(district)),
      filters.free ? t('events.card.free') : undefined,
      filters.q ? t('events.filters.searchLabel', { q: filters.q }) : undefined,
    ].filter((label): label is string => !!label)
  }

  return { filterLabels }
}
