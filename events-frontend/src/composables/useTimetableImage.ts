import { computed, toValue, type MaybeRefOrGetter } from 'vue'
import { useI18n } from 'vue-i18n'

import type { EventDetail } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import type { Locale } from '@/i18n/locales'
import { todayIso } from '@/lib/format'
import { lineupCredit } from '@/lib/lineupCredit'
import { countFeature } from '@/lib/outbound'
import { runningOrder } from '@/lib/runningOrder'
import { shareOrDownloadFile } from '@/lib/saveFile'
import { canonicalUrl, SITE_URL } from '@/lib/seo'

/**
 * An event's timetable as a picture (#7953), for the Share menu and the button above the running order. `save` returns
 * whether the visitor has the picture, and what the page tells them, `''` when the share sheet has said it. The code that
 * draws the picture loads with the click.
 * With `picks`, the keys of the visitor's sets, the picture marks those and mutes the others (#7965).
 */
export function useTimetableImage(event: MaybeRefOrGetter<EventDetail>) {
  const { t, locale } = useI18n()
  const { formatActs, formatDate, formatEventDates, formatWeekday } = useFormat()

  const floors = computed(() => runningOrder(toValue(event).lineup ?? []))

  async function save(
    picks: ReadonlySet<string> | null = null,
  ): Promise<{ saved: boolean; message: string }> {
    const night = toValue(event)
    if (!floors.value) return { saved: false, message: '' }
    countFeature('SHARE')
    const credit = lineupCredit(night)
    try {
      const { renderTimetableImage } = await import('@/lib/timetableImage')
      const image = await renderTimetableImage(floors.value, picks, {
        title: night.title ?? '',
        subtitle: [formatEventDates(night), night.venue?.name].filter(Boolean).join(' · '),
        site: new URL(SITE_URL).host,
        asOf: t('events.detail.timetable.asOf', { date: formatDate(todayIso()) }),
        credit: credit && `${t('events.detail.lineupFrom')} ${credit.host}`,
        url: canonicalUrl(locale.value as Locale, `/events/${night.slug ?? ''}`),
        weekday: formatWeekday,
        floor: (stage) => stage ?? '',
        acts: (set) => formatActs(set.entries),
      })
      const outcome = await shareOrDownloadFile(image, `${night.slug}-timetable.png`)
      return {
        saved: outcome !== 'cancelled',
        message: outcome === 'downloaded' ? t('events.detail.timetable.saved') : '',
      }
    } catch (error) {
      console.error('The timetable image failed', error)
      return { saved: false, message: t('events.detail.timetable.failed') }
    }
  }

  return { hasTimetable: computed(() => floors.value !== null), save }
}
