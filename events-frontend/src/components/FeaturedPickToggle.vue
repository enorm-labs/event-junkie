<script setup lang="ts">
/**
 * Sets and clears "Our pick" on the event (#7025), the badge every visitor sees. Only an account
 * the operator allowed sees it. A pick lasts until the end of the event's last day; the admin app
 * sets any other end. The page's own badge follows through `update:featured`; the public lists
 * follow once the read caches expire. `featured` comes out of those caches too, so after a reload
 * it can predate the pick: the stored state is read past them and wins.
 */
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { Sparkles } from '@lucide/vue'
import { Button } from '@/components/ui/button'
import { addFeaturedPick, fetchFeaturedPick, prepareCsrf, removeFeaturedPick } from '@/api/account'
import { ApiError } from '@/api/client'
import { useSession } from '@/composables/useSession'

const props = defineProps<{ slug: string; featured: boolean }>()
const emit = defineEmits<{ 'update:featured': [featured: boolean] }>()

const { t } = useI18n()
const { account } = useSession()

const busy = ref(false)
const problem = ref('')

/** What the server stores, or null while unknown. */
const stored = ref<boolean | null>(null)
let latestRead = 0

watch(
  [() => props.slug, () => account.value?.canPickFeatured === true],
  async ([slug, allowed]) => {
    const read = ++latestRead
    stored.value = null
    if (!allowed) return
    try {
      const found = await fetchFeaturedPick(slug)
      if (read === latestRead) stored.value = found
    } catch {
      // The button still works from the public answer.
    }
  },
  { immediate: true },
)

// Also when `featured` changes: the page's own refetch can put the cached state back.
watch([stored, () => props.featured], ([now, shown]) => {
  if (now !== null && now !== shown) emit('update:featured', now)
})

async function press() {
  if (busy.value) return
  busy.value = true
  problem.value = ''
  const { slug } = props
  const next = !props.featured
  // A read still on its way may predate this write.
  const write = ++latestRead
  try {
    await prepareCsrf()
    await (next ? addFeaturedPick(slug) : removeFeaturedPick(slug))
    if (write === latestRead) stored.value = next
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
