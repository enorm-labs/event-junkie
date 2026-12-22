<script lang="ts" setup>
/**
 * The account page's "Notifications" section (#3894, ADR-055): push on or off for this browser. Each browser
 * has its own switch, because a push subscription belongs to one browser. What a push is for is the bell on
 * each follow, on the Following page. Every bell starts off, so the first "on" offers to ring them all at once,
 * and the visitor chooses (ADR-055 rule 4). "Changes to my plans" is the account's, not the browser's: pushes about
 * events marked as interested or going (#4045), on by default. "Reminders on the day" (#4253) is the account's too:
 * a push on the day of such an event, on by default.
 */
import { onMounted, ref, type Ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { RouterLink } from 'vue-router'
import PageSection from '@/components/PageSection.vue'
import { Button } from '@/components/ui/button'
import {
  fetchFollows,
  prepareCsrf,
  setAllNotify,
  setChangePush,
  setReminderPush,
} from '@/api/account'
import { ApiError } from '@/api/client'
import { useLocalePath } from '@/composables/useLocalePath'
import { PushBrowserError, usePush } from '@/composables/usePush'
import { CHECKBOX_CLASS, UNDERLINED_LINK_CLASS } from '@/lib/utils'

const props = defineProps<{ changePush: boolean; reminderPush: boolean }>()

const { t } = useI18n()
const localePath = useLocalePath()
const { state, busy, transferText, load, turnOn, turnOff } = usePush()
const problem = ref('')
/** Follows with the bell off, offered once right after notifications go on; null when there is no offer. */
const offer = ref<number | null>(null)
const rung = ref<number | null>(null)
const changes = ref(props.changePush)
const reminders = ref(props.reminderPush)

/** Shows [enabled] at once, saves it, and goes back when the save fails. */
async function toggle(
  setting: Ref<boolean>,
  save: (enabled: boolean) => Promise<void>,
  enabled: boolean,
) {
  const before = setting.value
  setting.value = enabled
  try {
    await prepareCsrf()
    await save(enabled)
  } catch (e) {
    setting.value = before
    throw e
  }
}

const toggleChanges = (enabled: boolean) => toggle(changes, setChangePush, enabled)
const toggleReminders = (enabled: boolean) => toggle(reminders, setReminderPush, enabled)

async function enable() {
  // Where the transfer text shows beside this switch, the click is the consent it asks for (#6775).
  await turnOn(transferText.value)
  if (state.value !== 'on') return
  try {
    const silent = (await fetchFollows()).filter((follow) => follow.notify !== 'instant').length
    offer.value = silent > 0 ? silent : null
  } catch {
    // Only an offer: without the list, the bells stay as they are.
  }
}

async function ringAll() {
  offer.value = null
  await prepareCsrf()
  rung.value = await setAllNotify('instant')
}

async function run(action: () => Promise<void>) {
  problem.value = ''
  try {
    await action()
  } catch (e) {
    if (e instanceof PushBrowserError) problem.value = t('account.push.browserFailed')
    else if (e instanceof ApiError && e.status === 409) problem.value = t('account.push.tooMany')
    else problem.value = t('account.push.failed')
  }
}

onMounted(() => run(load))
</script>

<template>
  <PageSection :title="t('account.push.title')">
    <p class="text-body text-muted-foreground">
      {{ t('account.push.intro') }}
      <RouterLink
        :class="UNDERLINED_LINK_CLASS"
        :to="{ path: localePath('/following'), query: { tab: 'follows' } }"
      >
        {{ t('account.push.following') }}
      </RouterLink>
    </p>
    <p v-if="state === 'loading'" class="text-body text-muted-foreground">
      {{ t('common.states.loading') }}
    </p>
    <p v-else-if="state === 'homeScreen'" class="text-body">{{ t('account.push.homeScreen') }}</p>
    <p v-else-if="state === 'unsupported'" class="text-body">{{ t('account.push.unsupported') }}</p>
    <p v-else-if="state === 'unavailable'" class="text-body">{{ t('account.push.unavailable') }}</p>
    <p v-else-if="state === 'denied'" class="text-body">{{ t('account.push.denied') }}</p>
    <template v-else>
      <p class="text-body" role="status">
        {{ state === 'on' ? t('account.push.on') : t('account.push.off') }}
      </p>
      <Button
        :disabled="busy"
        data-testid="push-toggle"
        variant="outline"
        @click="run(state === 'on' ? turnOff : enable)"
      >
        {{ state === 'on' ? t('account.push.turnOff') : t('account.push.turnOn') }}
      </Button>
      <p
        v-if="state === 'off' && transferText"
        class="text-meta text-muted-foreground"
        data-testid="push-transfer"
      >
        {{ t('account.push.transfer') }}
        <RouterLink
          :class="UNDERLINED_LINK_CLASS"
          :to="{ path: localePath('/legal/privacy'), hash: '#account' }"
        >
          {{ t('account.push.transferLink') }}
        </RouterLink>
      </p>
    </template>
    <div v-if="offer !== null" class="space-y-3 border border-border p-4" role="group">
      <p class="text-body">{{ t('account.push.ringAll', { count: offer }) }}</p>
      <div class="flex flex-wrap gap-3">
        <Button data-testid="ring-all" @click="run(ringAll)">{{
          t('account.push.ringAllYes')
        }}</Button>
        <Button variant="outline" @click="offer = null">{{ t('account.push.ringAllNo') }}</Button>
      </div>
    </div>
    <p v-if="rung !== null" class="text-body" role="status">
      {{ t('account.push.ringAllDone', { count: rung }) }}
    </p>
    <label class="flex items-start gap-2 text-body">
      <input
        :checked="changes"
        :class="['mt-1', CHECKBOX_CLASS]"
        data-testid="change-push"
        type="checkbox"
        @change="run(() => toggleChanges(($event.target as HTMLInputElement).checked))"
      />
      <span>
        <span class="block">{{ t('account.push.changes') }}</span>
        <span class="block text-meta text-muted-foreground">{{
          t('account.push.changesHint')
        }}</span>
      </span>
    </label>
    <label class="flex items-start gap-2 text-body">
      <input
        :checked="reminders"
        :class="['mt-1', CHECKBOX_CLASS]"
        data-testid="reminder-push"
        type="checkbox"
        @change="run(() => toggleReminders(($event.target as HTMLInputElement).checked))"
      />
      <span>
        <span class="block">{{ t('account.push.reminders') }}</span>
        <span class="block text-meta text-muted-foreground">{{
          t('account.push.remindersHint')
        }}</span>
      </span>
    </label>
    <p v-if="problem" class="text-meta text-destructive" role="alert">{{ problem }}</p>
  </PageSection>
</template>
