<script lang="ts" setup>
/**
 * Every upcoming children's show in one list (#5079). The BFF hides a `for-children` event from the
 * default lists (EVENT_SCOPE.md §3.5), so this page and the "Für Kinder" filter on `/events` are where a
 * parent finds them.
 */
import { useI18n } from 'vue-i18n'
import BrowseEvents from '@/components/BrowseEvents.vue'
import { FOR_CHILDREN } from '@/lib/eventFeatures'

const { t } = useI18n()

const filters = { feature: [FOR_CHILDREN] }
</script>

<template>
  <BrowseEvents
    :empty="t('forChildren.empty')"
    :filters="filters"
    :subtitle="t('forChildren.subtitle')"
    :title="t('forChildren.title')"
    subject="errors.subject.forChildren"
  />
</template>
