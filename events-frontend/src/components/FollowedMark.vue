<script lang="ts" setup>
/**
 * The small raised tick after the name of an act the visitor follows (#7964), the one `FollowButton` shows for "Following".
 * It has no filled circle around it, because that reads as a "verified" badge.
 */
import { useI18n } from 'vue-i18n'
import { Check } from '@lucide/vue'

const { t } = useI18n()
</script>

<template>
  <!-- The word joiner and the nowrap together keep the tick on the line of the name's last word. -->
  <span aria-hidden="true" class="whitespace-nowrap" data-testid="followed-act"
    >&#x2060;<Check
      class="relative -top-1.25 ml-0.75 inline size-2.75 text-muted-foreground"
      stroke-width="3" /></span
  ><span class="sr-only">{{ ` ${t('events.detail.followedAct')}` }}</span>
</template>
