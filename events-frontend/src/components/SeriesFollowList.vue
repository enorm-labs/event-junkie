<script setup lang="ts">
/**
 * The recurring nights the visitor follows (#6935), on the Following page's follows tab. Each links its next date; a
 * night that pauses has none and stays listed. The bell and the removal go by the follow's id, so a paused night is
 * reachable too.
 */
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { RouterLink } from 'vue-router'
import ErrorLine from '@/components/ErrorLine.vue'
import FollowBell from '@/components/FollowBell.vue'
import SectionLabel from '@/components/SectionLabel.vue'
import { Button } from '@/components/ui/button'
import { prepareCsrf, unfollow, type Notify } from '@/api/account'
import type { SeriesFollow } from '@/api/types'
import { useLocalePath } from '@/composables/useLocalePath'
import { CARD_LIST_CLASS, TEXT_LINK_CLASS } from '@/lib/utils'

const props = defineProps<{ nights: SeriesFollow[]; bells: boolean }>()
const emit = defineEmits<{ change: [] }>()

const { t } = useI18n()
const localePath = useLocalePath()

const busy = ref<string | null>(null)
const problem = ref('')
let csrfReady: Promise<void> | null = null

function bellOf(night: SeriesFollow): Notify {
  return night.notify === 'instant' ? 'instant' : 'off'
}

async function remove(night: SeriesFollow) {
  if (busy.value) return
  busy.value = night.id
  problem.value = ''
  try {
    csrfReady ??= prepareCsrf()
    await csrfReady
    await unfollow('series-follow', night.id)
    emit('change')
  } catch {
    problem.value = t('account.follow.failed')
  } finally {
    busy.value = null
  }
}
</script>

<template>
  <section v-if="props.nights.length" class="space-y-4" data-testid="followed-nights">
    <SectionLabel as="h2">{{
      t('account.series.list', { count: props.nights.length })
    }}</SectionLabel>
    <ErrorLine v-if="problem">{{ problem }}</ErrorLine>
    <ul :class="CARD_LIST_CLASS">
      <li
        v-for="night in props.nights"
        :key="night.id"
        class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 py-3"
      >
        <div class="min-w-0">
          <RouterLink
            v-if="night.nextSlug"
            :class="['text-body font-medium', TEXT_LINK_CLASS]"
            :to="localePath(`/events/${night.nextSlug}`)"
            >{{ night.name }}</RouterLink
          >
          <p v-else class="text-body font-medium">{{ night.name }}</p>
          <p class="text-meta text-muted-foreground">
            {{ night.venueName }} ·
            {{ night.nextSlug ? t('account.series.kind') : t('account.series.paused') }}
          </p>
        </div>
        <div class="flex items-center gap-2">
          <FollowBell
            v-if="bells"
            :initially="bellOf(night)"
            kind="series-follow"
            :name="night.name"
            :slug="night.id"
          />
          <Button
            :aria-label="t('account.series.removeLabel', { name: night.name })"
            :disabled="busy !== null"
            size="sm"
            variant="outline"
            @click="remove(night)"
          >
            {{ t('account.series.remove') }}
          </Button>
        </div>
      </li>
    </ul>
  </section>
</template>
