<script setup lang="ts">
/**
 * The event page's action row: the page's own buttons from the slot, then the Share menu with
 * the timetable image and the calendar entries added (#2564), then the `after` slot, "Report a problem" (#5605). `status`
 * is the row's live region, which Share and the report both write to.
 */
import { computed, useTemplateRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { CalendarPlus, ImageDown } from '@lucide/vue'
import { DropdownMenuItem } from '@/components/ui/dropdown-menu'
import ActionStatusLine from '@/components/ActionStatusLine.vue'
import ShareMenu from '@/components/ShareMenu.vue'
import OutboundMark from '@/components/OutboundMark.vue'
import type { EventDetail } from '@/api/types'
import {
  eventCalendarEntry,
  googleCalendarUrl,
  toIcs,
  type CalendarEntry,
  type CalendarTexts,
} from '@/lib/addToCalendar'
import { isPastEvent } from '@/lib/format'
import { countFeature } from '@/lib/outbound'
import { downloadFile } from '@/lib/saveFile'
import { canonicalUrl } from '@/lib/seo'
import { useTimetableImage } from '@/composables/useTimetableImage'
import type { Locale } from '@/i18n/locales'

const props = defineProps<{ event: EventDetail }>()

const { t, locale } = useI18n()

const pageUrl = computed(() =>
  canonicalUrl(locale.value as Locale, `/events/${props.event.slug ?? ''}`),
)

const status = defineModel<string>('status', { default: '' })
const emit = defineEmits<{ close: [] }>()
const shareMenu = useTemplateRef<{ focus: () => void }>('shareMenu')
defineExpose({ focusShare: () => shareMenu.value?.focus() })

const calendarTexts = computed((): CalendarTexts => ({
  movedTo: (venue) => t('events.status.movedTo', { venue }),
  movedFrom: (venue) => t('events.status.movedFrom', { venue }),
  postponed: t('events.status.postponedNote'),
  cancelled: t('events.status.CANCELLED'),
  startEstimated: t('events.detail.share.startEstimated'),
  endEstimated: t('events.detail.share.endEstimated'),
}))

// A cancelled or postponed night, or one that is over, is nothing to put in a calendar. The
// estimate notes go only into the entry; the page says them in the When block (EventWhen).
const calendarEntry = computed((): CalendarEntry | null => {
  const event = props.event
  if (isPastEvent(event) || event.status === 'CANCELLED' || event.status === 'POSTPONED')
    return null
  return eventCalendarEntry(event, pageUrl.value, calendarTexts.value)
})

const googleUrl = computed(() =>
  calendarEntry.value ? googleCalendarUrl(calendarEntry.value) : null,
)

function downloadIcs(): void {
  const entry = calendarEntry.value
  if (!entry) return
  countFeature('ADD_TO_CALENDAR')
  downloadFile(
    new Blob([toIcs(entry)], { type: 'text/calendar;charset=utf-8' }),
    `${props.event.slug}.ics`,
  )
}

const { hasTimetable, save } = useTimetableImage(() => props.event)

async function saveTimetable(): Promise<void> {
  status.value = (await save()).message
}
</script>

<template>
  <section class="space-y-2">
    <div class="flex flex-wrap gap-2 sm:gap-3">
      <slot />
      <ShareMenu
        ref="shareMenu"
        v-model:status="status"
        compact
        :title="event.title"
        :url="pageUrl"
      >
        <DropdownMenuItem v-if="hasTimetable" @select="saveTimetable">
          <ImageDown aria-hidden="true" />
          {{ t('events.detail.timetable.save') }}
        </DropdownMenuItem>
        <template v-if="calendarEntry">
          <DropdownMenuItem @select="downloadIcs">
            <CalendarPlus aria-hidden="true" />
            {{ t('events.detail.share.ics') }}
          </DropdownMenuItem>
          <DropdownMenuItem v-if="googleUrl" as-child @select="countFeature('ADD_TO_CALENDAR')">
            <a :href="googleUrl" rel="noopener noreferrer" target="_blank">
              <CalendarPlus aria-hidden="true" />
              {{ t('events.detail.share.google') }}
              <OutboundMark />
            </a>
          </DropdownMenuItem>
        </template>
      </ShareMenu>
      <slot name="after" />
    </div>
    <ActionStatusLine v-model="status" @close="emit('close')" />
  </section>
</template>
