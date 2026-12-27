<script lang="ts" setup>
/**
 * The venue list's access filter (#7094): the wheelchair level as a choice of one, then the other access tags as
 * checkboxes that combine with AND, like the feature filter. The levels are a choice of one because a venue carries
 * one level, so ticking two would match nothing; "at least partly" covers the visitor who manages one step.
 * It looks and behaves like `MultiSelectFilter`: every change applies at once, counts disable an option that leaves
 * no venue, and it holds no URL logic.
 */
import { computed, useId } from 'vue'
import { ChevronDown } from '@lucide/vue'
import { PopoverClose } from 'reka-ui'
import { useI18n } from 'vue-i18n'
import type { FilterOption } from '@/components/MultiSelectFilter.vue'
import { Button } from '@/components/ui/button'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { CHECKBOX_CLASS, cn, FIELD_CLASS } from '@/lib/utils'

export type WheelchairChoice = 'full' | 'partial'

const props = defineProps<{
  /** The checkbox options, in display order. */
  options: readonly FilterOption[]
  selected: readonly string[]
  wheelchair?: WheelchairChoice
  /** Venues per tag if it is chosen, as `/venues/feature-counts` returns them. Omitted: no counts. */
  counts?: Readonly<Record<string, number>>
  class?: string
}>()

const emit = defineEmits<{ change: [value: { wheelchair?: WheelchairChoice; tags: string[] }] }>()

const { t } = useI18n()
const hintId = useId()
const radioName = useId()

const levels = computed(() => [
  { value: undefined, label: t('venues.wheelchairAny') },
  { value: 'full' as const, label: t('venues.wheelchairFull') },
  { value: 'partial' as const, label: t('venues.wheelchairPartial') },
])

/** The BFF counts the levels without the current choice, and they exclude each other, so "partial" is their sum. */
function levelCount(value: WheelchairChoice | undefined): number | undefined {
  if (!props.counts || value === undefined) return undefined
  const full = props.counts['wheelchair-accessible'] ?? 0
  return value === 'full' ? full : full + (props.counts['partly-wheelchair-accessible'] ?? 0)
}

function count(value: string): number | undefined {
  return props.counts ? (props.counts[value] ?? 0) : undefined
}

const active = computed(() => props.selected.length + (props.wheelchair ? 1 : 0))

const summary = computed(() => {
  if (active.value === 0) return t('venues.allAccess')
  if (active.value > 1) return t('venues.accessSelected', { n: active.value })
  if (props.wheelchair) return levels.value.find((level) => level.value === props.wheelchair)!.label
  return (
    props.options.find((option) => option.value === props.selected[0])?.label ?? props.selected[0]
  )
})

function chooseLevel(value: WheelchairChoice | undefined) {
  emit('change', { wheelchair: value, tags: [...props.selected] })
}

function toggle(value: string, checked: boolean) {
  const next = new Set(props.selected)
  if (checked) next.add(value)
  else next.delete(value)
  emit('change', {
    wheelchair: props.wheelchair,
    tags: props.options.filter((option) => next.has(option.value)).map((option) => option.value),
  })
}
</script>

<template>
  <Popover>
    <!-- eslint-disable shadcn/require-static-classes -- FIELD_CLASS lives in lib/utils, shared with BaseInput and BaseSelect -->
    <PopoverTrigger
      :aria-label="`${t('venues.byAccess')}: ${summary}`"
      :class="cn(FIELD_CLASS, 'flex items-center justify-between gap-2 text-left', props.class)"
    >
      <!-- eslint-enable shadcn/require-static-classes -->
      <span class="truncate">{{ summary }}</span>
      <ChevronDown aria-hidden="true" class="size-4 shrink-0 text-muted-foreground" />
    </PopoverTrigger>
    <PopoverContent :collision-padding="8" align="start" class="w-64">
      <p :id="hintId" class="mb-2 text-meta text-muted-foreground">{{ t('venues.accessHint') }}</p>
      <fieldset class="mb-3 flex flex-col gap-1">
        <legend class="mb-1 text-meta font-medium">{{ t('venues.wheelchair') }}</legend>
        <label
          v-for="level in levels"
          :key="level.value ?? 'any'"
          class="flex min-h-8 items-center gap-2 has-disabled:text-muted-foreground"
        >
          <input
            :checked="wheelchair === level.value"
            :class="CHECKBOX_CLASS"
            :disabled="levelCount(level.value) === 0 && wheelchair !== level.value"
            :name="radioName"
            type="radio"
            @change="chooseLevel(level.value)"
          />
          {{ level.label }}
          <span
            v-if="levelCount(level.value) !== undefined"
            class="ml-auto text-meta text-muted-foreground tabular-nums"
            >{{ levelCount(level.value) }}</span
          >
        </label>
      </fieldset>
      <fieldset :aria-describedby="hintId" class="flex flex-col gap-1">
        <legend class="sr-only">{{ t('venues.byAccess') }}</legend>
        <label
          v-for="option in options"
          :key="option.value"
          class="flex min-h-8 items-center gap-2 has-disabled:text-muted-foreground"
        >
          <input
            :checked="selected.includes(option.value)"
            :class="CHECKBOX_CLASS"
            :disabled="count(option.value) === 0 && !selected.includes(option.value)"
            type="checkbox"
            @change="toggle(option.value, ($event.target as HTMLInputElement).checked)"
          />
          {{ option.label }}
          <span
            v-if="count(option.value) !== undefined"
            class="ml-auto text-meta text-muted-foreground tabular-nums"
            >{{ count(option.value) }}</span
          >
        </label>
      </fieldset>
      <div class="mt-2 flex justify-between gap-2">
        <Button
          :disabled="!active"
          size="sm"
          type="button"
          variant="ghost"
          @click="emit('change', { wheelchair: undefined, tags: [] })"
        >
          {{ t('venues.clearAccess') }}
        </Button>
        <PopoverClose as-child>
          <Button size="sm" type="button">{{ t('common.actions.done') }}</Button>
        </PopoverClose>
      </div>
    </PopoverContent>
  </Popover>
</template>
