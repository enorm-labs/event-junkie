<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { type Festival, fetchFestivals, festivalsOn } from '@/api/festivals'
import { errorText } from '@/lib/errorText'

/**
 * The festival select of the event editor, which loads the festivals itself. [failed] tells the
 * editor that the read failed, so its save leaves the stored link alone.
 */
const props = defineProps<{ eventDate: string; storedId: number | null | undefined }>()
const festivalId = defineModel<number | null>({ required: true })
const failed = defineModel<boolean>('failed', { required: true })

const festivals = ref<Festival[]>([])
const loadError = ref<string | null>(null)

/** The festivals whose days hold the date, and the stored one even when they do not, so an edit never drops an untouched link. */
const options = computed(() => {
  const matching = festivalsOn(festivals.value, props.eventDate)
  const stored = festivals.value.find((festival) => festival.id === props.storedId)
  return stored && !matching.includes(stored) ? [...matching, stored] : matching
})

onMounted(async () => {
  failed.value = false
  try {
    festivals.value = await fetchFestivals()
  } catch (e) {
    loadError.value = errorText(e)
    failed.value = true
  }
})
</script>

<template>
  <label class="flex flex-col gap-1.5" for="edit-festival">
    <span class="text-sm font-medium">Festival</span>
    <p v-if="loadError" class="text-sm text-destructive" role="alert">
      {{ loadError }}
    </p>
    <select
      v-else
      v-model="festivalId"
      aria-describedby="edit-festival-hint"
      class="h-8 rounded-lg border border-input bg-transparent px-2.5 text-sm focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
      id="edit-festival"
      name="festivalId"
    >
      <option :value="null">None</option>
      <option v-for="festival in options" :key="festival.id" :value="festival.id">
        {{ festival.name }}
      </option>
    </select>
    <span id="edit-festival-hint" class="text-xs text-muted-foreground">
      The festivals whose days include {{ eventDate }}. The site shows the festival's name on the
      event, and no import changes it.
    </span>
  </label>
</template>
