<script lang="ts" setup>
// The other upcoming dates of the same night at the same venue (#6931). The BFF groups them by
// title, so a weekly night and a play's run both list here. A recurring night can be followed (#6935).
import { computed, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { Button } from '@/components/ui/button'
import FollowButton from '@/components/FollowButton.vue'
import SectionLabel from '@/components/SectionLabel.vue'
import type { SeriesDate } from '@/api/types'
import { useLocalePath } from '@/composables/useLocalePath'
import { formatDayMonth, formatTime, formatWeekday } from '@/lib/format'
import { CARD_LIST_CLASS } from '@/lib/utils'

const props = defineProps<{
  dates: SeriesDate[]
  /** The event this page shows: a night is followed by one of its dates. */
  slug: string
  title: string
  followable: boolean
}>()

const { t, locale } = useI18n()
const localePath = useLocalePath()

/** A short run shows whole; a longer one its next dates, and a press shows the rest. */
const SHOWN = 4
const expanded = ref(false)
const shown = computed(() =>
  expanded.value || props.dates.length <= SHOWN + 1 ? props.dates : props.dates.slice(0, SHOWN),
)
</script>

<template>
  <section v-if="dates.length" class="space-y-3" data-testid="more-dates">
    <SectionLabel>{{ t('events.detail.moreDates') }}</SectionLabel>
    <ul :class="CARD_LIST_CLASS">
      <li v-for="date in shown" :key="date.slug">
        <RouterLink
          class="group flex items-baseline gap-4 py-2.5 text-body"
          :to="localePath(`/events/${date.slug}`)"
        >
          <span class="w-10 shrink-0 font-mono text-meta text-muted-foreground uppercase">{{
            formatWeekday(date.eventDate, locale)
          }}</span>
          <span class="font-medium tabular-nums group-hover:text-primary">{{
            formatDayMonth(date.eventDate, locale)
          }}</span>
          <span v-if="date.soldOut" class="text-destructive">{{ t('events.card.soldOut') }}</span>
          <span v-if="date.startTime" class="ml-auto text-muted-foreground tabular-nums">{{
            formatTime(date.startTime)
          }}</span>
        </RouterLink>
      </li>
    </ul>
    <div class="flex flex-wrap items-center gap-3">
      <FollowButton
        v-if="followable"
        kind="series"
        :label="t('events.detail.followNight')"
        :name="title"
        :slug="slug"
      />
      <Button v-if="shown.length < dates.length" size="sm" variant="ghost" @click="expanded = true">
        {{ t('events.detail.allDates', { count: dates.length }) }}
      </Button>
    </div>
  </section>
</template>
