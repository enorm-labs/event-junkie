<script lang="ts" setup>
import { RouterLink } from 'vue-router'
import { useI18n } from 'vue-i18n'
import ListenLinks from '@/components/ListenLinks.vue'
import type { LineupEntry } from '@/api/types'
import { useLocalePath } from '@/composables/useLocalePath'

/**
 * The acts of one lineup row: one act, the DJs of a `b2b` slot joined by "b2b" (#5745), or an act and its featured guests,
 * `Anna feat. Berta & Cleo` (#5751). Each keeps its own link.
 */
const props = defineProps<{
  entries: LineupEntry[]
  /** Leaves out the listen links, and lets a long name wrap, for a narrow timetable column. */
  namesOnly?: boolean
}>()

const { t } = useI18n()
const localePath = useLocalePath()

/** The word before the act at [index]; a slot without a join is a `b2b`, as every slot was before #5751. */
function joinWord(index: number): string {
  if (props.entries[0]?.slotJoin !== 'FEAT') return t('events.detail.b2b')
  return index === 1 ? t('events.detail.feat') : t('events.detail.featAnd')
}
</script>

<template>
  <template v-if="entries.length === 1">
    <RouterLink
      v-if="entries[0]!.artist?.slug"
      :to="localePath(`/artists/${entries[0]!.artist.slug}`)"
      class="hover:text-primary"
    >
      {{ entries[0]!.artist.name }}
    </RouterLink>
    <template v-else>{{ entries[0]!.artist?.name }}</template>
    <ListenLinks v-if="!namesOnly" :artist="entries[0]!.artist" :role="entries[0]!.role" />
  </template>
  <template v-else>
    <!-- The names flow as one line of text; the links follow on one row, each group named for its act. -->
    <span class="block">
      <template v-for="(entry, index) in entries" :key="entry.artist?.slug ?? entry.artist?.name">
        <span v-if="index > 0" class="font-normal text-muted-foreground">
          {{ ` ${joinWord(index)} ` }}
        </span>
        <RouterLink
          v-if="entry.artist?.slug"
          :to="localePath(`/artists/${entry.artist.slug}`)"
          :class="['hover:text-primary', !namesOnly && 'whitespace-nowrap']"
          >{{ entry.artist.name }}</RouterLink
        ><span v-else :class="!namesOnly && 'whitespace-nowrap'">{{ entry.artist?.name }}</span>
      </template>
    </span>
    <span v-if="!namesOnly" class="flex flex-wrap gap-x-5">
      <ListenLinks
        v-for="entry in entries"
        :key="entry.artist?.slug ?? entry.artist?.name"
        :artist="entry.artist"
        :label="entry.artist?.name"
        :role="entry.role"
      />
    </span>
  </template>
</template>
