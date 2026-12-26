<script setup lang="ts">
import { computed } from 'vue'

import { ARTIST_ROLES, type EventArtist, type EventType, newActRole } from '@/api/events'
import type { NamedRow } from '@/api/names'
import NamePicker from '@/components/NamePicker.vue'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import type { SetTimes } from '@/composables/useEventForm'

/**
 * The event editor's lineup: each act's stage, role, b2b slot and set times. [nights] labels the
 * nights a set can be on, and is empty on a one-night event. [pick] passes a new act's row up, so
 * the editor knows its name.
 */
const props = defineProps<{
  eventType: EventType
  nameOf: (artistId: number) => string
  nights: string[]
}>()
const emit = defineEmits<{ pick: [row: NamedRow] }>()
const lineup = defineModel<EventArtist[]>('lineup', { required: true })
const times = defineModel<Record<number, SetTimes>>('times', { required: true })
const stages = defineModel<Record<number, string>>('stages', { required: true })
const b2b = defineModel<Record<number, number | null>>('b2b', { required: true })

const lineupIds = computed(() => lineup.value.map((artist) => artist.artistId))

/** The slot numbers to offer: enough for every act to have a partner, and every number chosen now. */
const b2bNumbers = computed(() => {
  const chosen = Object.values(b2b.value).filter((slot): slot is number => slot !== null)
  const count = Math.max(1, Math.floor(lineup.value.length / 2), ...chosen)
  return Array.from({ length: count }, (_, index) => index + 1)
})

/** The stages already on the lineup, offered while typing so one floor keeps one spelling. */
const knownStages = computed(() =>
  [...new Set(Object.values(stages.value).map((stage) => stage.trim()))].filter(Boolean).sort(),
)

/** A new act goes to the bottom of the bill, with the role the selected type gives it. */
function addArtist(row: NamedRow) {
  emit('pick', row)
  times.value[row.id] ??= { day: 0, start: '', end: '' }
  stages.value[row.id] ??= ''
  b2b.value[row.id] ??= null
  const last = Math.max(-1, ...lineup.value.map((artist) => artist.billingOrder))
  lineup.value.push({
    artistId: row.id,
    role: newActRole(props.eventType, lineup.value.length),
    billingOrder: last + 1,
    stage: null,
  })
}

function removeArtist(artistId: number) {
  lineup.value = lineup.value.filter((artist) => artist.artistId !== artistId)
}
</script>

<template>
  <section class="flex flex-col gap-2" aria-labelledby="lineup-heading">
    <h3 id="lineup-heading" class="text-sm font-medium">Lineup</h3>
    <p id="lineup-times-hint" class="text-xs text-muted-foreground">
      Set times are Berlin time. A start before the doors or start of the event is the next day, and
      an end before its start is the day after<template v-if="nights.length"
        >, both counted from the night the set is on</template
      >. Acts with one b2b number play back to back on one stage; a number with one act, or acts on
      two stages, is cleared on save. A changed stage, time or b2b pins <code>lineup</code>.
    </p>
    <ol v-if="lineup.length" class="flex flex-col gap-1.5">
      <li
        v-for="artist in lineup"
        :key="artist.artistId"
        class="flex flex-wrap items-center gap-x-2 gap-y-1"
        data-testid="lineup-row"
      >
        <!-- On a phone a long name takes its own line, above its role and Remove. -->
        <span class="min-w-40 flex-1 truncate text-sm" :title="nameOf(artist.artistId)">
          {{ nameOf(artist.artistId) }}
        </span>
        <Input
          v-model="stages[artist.artistId]"
          :aria-label="`Stage of ${nameOf(artist.artistId)}`"
          class="h-7 w-32 text-xs"
          aria-describedby="lineup-times-hint"
          data-testid="stage"
          list="lineup-stages"
          placeholder="Stage"
        />
        <select
          v-model="artist.role"
          :aria-label="`Role of ${nameOf(artist.artistId)}`"
          class="h-7 rounded-lg border border-input bg-transparent px-2 text-xs focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
        >
          <option v-for="role in ARTIST_ROLES" :key="role" :value="role">{{ role }}</option>
        </select>
        <select
          v-model="b2b[artist.artistId]"
          :aria-label="`b2b slot of ${nameOf(artist.artistId)}`"
          aria-describedby="lineup-times-hint"
          class="h-7 rounded-lg border border-input bg-transparent px-2 text-xs focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
          data-testid="b2b"
        >
          <option :value="null">Solo</option>
          <option v-for="slot in b2bNumbers" :key="slot" :value="slot">b2b {{ slot }}</option>
        </select>
        <select
          v-if="nights.length"
          v-model="times[artist.artistId]!.day"
          :aria-label="`Night of the set of ${nameOf(artist.artistId)}`"
          aria-describedby="lineup-times-hint"
          class="h-7 rounded-lg border border-input bg-transparent px-2 text-xs focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
          data-testid="set-night"
        >
          <option v-for="(label, day) in nights" :key="day" :value="day">{{ label }}</option>
        </select>
        <span class="flex items-center gap-1">
          <Input
            v-model="times[artist.artistId]!.start"
            :aria-label="`Set start of ${nameOf(artist.artistId)}`"
            aria-describedby="lineup-times-hint"
            class="h-7 w-24 text-xs"
            data-testid="set-start"
            type="time"
          />
          <span aria-hidden="true" class="text-xs text-muted-foreground">–</span>
          <Input
            v-model="times[artist.artistId]!.end"
            :aria-label="`Set end of ${nameOf(artist.artistId)}`"
            aria-describedby="lineup-times-hint"
            class="h-7 w-24 text-xs"
            data-testid="set-end"
            type="time"
          />
        </span>
        <Button
          :aria-label="`Remove ${nameOf(artist.artistId)}`"
          size="xs"
          type="button"
          variant="outline"
          @click="removeArtist(artist.artistId)"
        >
          Remove
        </Button>
      </li>
    </ol>
    <p v-else class="text-sm text-muted-foreground">No artists.</p>
    <datalist id="lineup-stages">
      <option v-for="stage in knownStages" :key="stage" :value="stage" />
    </datalist>
    <NamePicker
      id="add-artist"
      :exclude="lineupIds"
      kind="artists"
      label="Add an artist"
      @pick="addArtist"
    />
  </section>
</template>
