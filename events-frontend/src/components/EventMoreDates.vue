<script lang="ts" setup>
// The other upcoming dates of the same night at the same venue (#6931). The BFF groups them by
// title, so a weekly night and a play's run both list here.
import { RouterLink } from 'vue-router'
import { useI18n } from 'vue-i18n'
import SectionLabel from '@/components/SectionLabel.vue'
import type { SeriesDate } from '@/api/types'
import { useLocalePath } from '@/composables/useLocalePath'
import { formatShortDate, formatTime } from '@/lib/format'
import { TEXT_LINK_CLASS } from '@/lib/utils'

defineProps<{ dates: SeriesDate[] }>()

const { t, locale } = useI18n()
const localePath = useLocalePath()
</script>

<template>
  <section v-if="dates.length" class="space-y-1" data-testid="more-dates">
    <SectionLabel>{{ t('events.detail.moreDates') }}</SectionLabel>
    <ul class="flex flex-wrap gap-x-4 gap-y-1 text-body">
      <li v-for="date in dates" :key="date.slug">
        <RouterLink :to="localePath(`/events/${date.slug}`)" :class="TEXT_LINK_CLASS">
          {{ formatShortDate(date.eventDate, locale)
          }}<template v-if="date.startTime"> · {{ formatTime(date.startTime) }}</template>
        </RouterLink>
        <span v-if="date.soldOut" class="text-muted-foreground">
          · {{ t('events.card.soldOut') }}</span
        >
      </li>
    </ul>
  </section>
</template>
