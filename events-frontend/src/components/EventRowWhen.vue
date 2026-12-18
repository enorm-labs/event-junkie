<script lang="ts" setup>
import type { EventSummary } from '@/api/types'
import { useFormat } from '@/composables/useFormat'

/** A compact row's date and time, which `EventRow` places in a column or on its second line. */
defineProps<{ event: EventSummary; timeHint?: string | null }>()

const { formatShortDate, formatRowTime } = useFormat()
</script>

<template>
  {{ formatShortDate(event.eventDate) }}
  ·
  <span :title="timeHint ?? undefined">
    {{ formatRowTime(event) }}
    <span v-if="timeHint" class="sr-only">({{ timeHint }})</span>
  </span>
</template>
