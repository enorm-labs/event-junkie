<script lang="ts" setup>
/**
 * The bell on one follow (#3894): on, every browser with notifications on gets a push when a new date of it
 * is stored. It changes at once and goes back with a message if the BFF refuses, as FollowButton does.
 * Rung in a browser that could take push but has none, it also asks for the permission (#6784). A refusal keeps the bell,
 * which still reaches the visitor's other browsers.
 */
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Bell, BellOff } from '@lucide/vue'
import { Button } from '@/components/ui/button'
import { type FollowTarget, type Notify, prepareCsrf, setNotify } from '@/api/account'
import { usePush } from '@/composables/usePush'

const props = defineProps<{
  kind: FollowTarget
  slug: string
  name: string
  initially: Notify
}>()

const emit = defineEmits<{ change: [notify: Notify] }>()

const { t } = useI18n()
const push = usePush()
const on = ref(props.initially === 'instant')
const busy = ref(false)
const problem = ref('')

async function toggle() {
  if (busy.value) return
  const was = on.value
  busy.value = true
  problem.value = ''
  on.value = !was
  // Before the first await: a browser shows the permission prompt only from the click itself.
  const asking = !was && push.state.value === 'off' ? push.turnOn().catch(() => undefined) : null
  try {
    await prepareCsrf()
    await setNotify(props.kind, props.slug, was ? 'off' : 'instant')
    await asking
    emit('change', was ? 'off' : 'instant')
  } catch {
    on.value = was
    problem.value = t('account.push.failed')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="flex items-center gap-2">
    <p v-if="problem" class="text-meta text-destructive" role="alert">{{ problem }}</p>
    <Button
      :aria-label="t('account.push.bell', { name })"
      :aria-pressed="on"
      :disabled="busy"
      :title="on ? t('account.push.bellOn') : t('account.push.bellOff')"
      size="icon"
      variant="ghost"
      @click="toggle"
    >
      <Bell v-if="on" aria-hidden="true" />
      <BellOff v-else aria-hidden="true" class="text-muted-foreground" />
    </Button>
  </div>
</template>
