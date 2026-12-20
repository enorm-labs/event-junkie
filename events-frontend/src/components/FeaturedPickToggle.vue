<script setup lang="ts">
/**
 * Sets and clears "Our pick" on the event (#7025), the badge every visitor sees. Only an account
 * the operator allowed sees it. A pick lasts until the end of the event's last day; the admin app
 * sets any other end. The page's own badge follows through `update:featured`; the public lists
 * follow once the BFF's read cache expires.
 */
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Sparkles } from '@lucide/vue'
import { Button } from '@/components/ui/button'
import { addFeaturedPick, removeFeaturedPick } from '@/api/account'
import { ApiError } from '@/api/client'
import { useSession } from '@/composables/useSession'

const props = defineProps<{ slug: string; featured: boolean }>()
const emit = defineEmits<{ 'update:featured': [featured: boolean] }>()

const { t } = useI18n()
const { account } = useSession()

const busy = ref(false)
const problem = ref('')

async function press() {
  if (busy.value) return
  busy.value = true
  problem.value = ''
  const next = !props.featured
  try {
    await (next ? addFeaturedPick(props.slug) : removeFeaturedPick(props.slug))
    emit('update:featured', next)
  } catch (e) {
    const over = e instanceof ApiError && e.status === 409
    problem.value = t(over ? 'account.featuredPick.over' : 'account.featuredPick.failed')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div v-if="account?.canPickFeatured" class="flex flex-wrap items-center gap-3">
    <Button :aria-pressed="featured" data-testid="featured-pick" variant="outline" @click="press">
      <Sparkles aria-hidden="true" />
      {{ t('account.featuredPick.label') }}
    </Button>
    <span class="text-body text-destructive empty:hidden" role="status">{{ problem }}</span>
  </div>
</template>
