<script setup lang="ts">
/**
 * Picks the event for the Instagram posts. Only an account the operator allowed sees it, and no
 * visitor sees the pick: "Our pick" on the cards is the admin app's `featuredUntil`.
 */
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Pin } from '@lucide/vue'
import { Button } from '@/components/ui/button'
import { usePostPicks } from '@/composables/usePostPicks'
import { useSession } from '@/composables/useSession'

const props = defineProps<{ slug: string }>()

const { t } = useI18n()
const { account } = useSession()
const { picks, toggle } = usePostPicks()

const busy = ref(false)
const problem = ref('')

async function press() {
  if (busy.value) return
  busy.value = true
  problem.value = ''
  try {
    await toggle(props.slug)
  } catch {
    problem.value = t('account.postPick.failed')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div v-if="account?.canPickPosts" class="flex flex-wrap items-center gap-3">
    <Button
      :aria-pressed="picks.has(slug)"
      data-testid="post-pick"
      variant="outline"
      @click="press"
    >
      <Pin aria-hidden="true" />
      {{ t('account.postPick.label') }}
    </Button>
    <span class="text-body text-destructive empty:hidden" role="status">{{ problem }}</span>
  </div>
</template>
