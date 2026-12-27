<script lang="ts" setup>
import { ChevronDown } from '@lucide/vue'
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { EventSummary } from '@/api/types'
import EventCard from '@/components/EventCard.vue'
import EventRow from '@/components/EventRow.vue'
import { useCompactView } from '@/composables/useCompactView'
import { CARD_GRID_CLASS, CARD_LIST_CLASS } from '@/lib/utils'

/**
 * The long runs a day list folds away on the days between their opening and their last days
 * (`lib/longRuns.ts`). Collapsed at the end of the list, as the same cards or rows the list above
 * draws, so a run looks the same whether it is folded or not.
 */
withDefaults(
  defineProps<{
    events: EventSummary[]
    /** The heading level of the cards above it, which belongs to the page — see `EventCard.vue`. */
    as?: 'h2' | 'h3' | 'h4'
  }>(),
  { as: 'h3' },
)

const { t } = useI18n()
const { compact } = useCompactView()

// Kept on the history entry, beside the router's scroll position, so Back from an event in the
// block reopens it where the visitor left off, while a fresh visit starts collapsed.
const OPEN_STATE_KEY = 'alsoRunningOpen'
const open = ref(window.history.state?.[OPEN_STATE_KEY] === true)

function onToggle(event: Event) {
  open.value = (event.target as HTMLDetailsElement).open
  window.history.replaceState({ ...window.history.state, [OPEN_STATE_KEY]: open.value }, '')
}
</script>

<template>
  <!-- The compact list above already closes with a rule, so here a second one would stack under it. -->
  <details
    v-if="events.length"
    :class="['group', !compact && 'border-t border-border pt-4']"
    :open="open"
    @toggle="onToggle"
  >
    <!-- At the body size beside the cards above, the block was easy to miss; the chevron says it opens. -->
    <summary
      class="cursor-pointer list-none text-lede font-medium [&::-webkit-details-marker]:hidden"
    >
      <span class="inline-flex items-center gap-2">
        {{ t('events.alsoRunning.title') }}
        <span class="text-muted-foreground tabular-nums">({{ events.length }})</span>
        <ChevronDown
          aria-hidden="true"
          class="size-5 text-muted-foreground transition-transform group-open:rotate-180 motion-reduce:transition-none"
        />
      </span>
      <!-- The title alone reads as "more of the list"; the hint says why these are folded away. -->
      <span class="mt-1 block text-body font-normal text-muted-foreground">
        {{ t('events.alsoRunning.hint') }}
      </span>
    </summary>
    <div v-if="compact" :class="['mt-4', CARD_LIST_CLASS]">
      <EventRow v-for="event in events" :key="event.slug" :event="event" :as="as" />
    </div>
    <div v-else :class="['mt-4', CARD_GRID_CLASS]">
      <EventCard v-for="event in events" :key="event.slug" :event="event" :as="as" />
    </div>
  </details>
</template>
