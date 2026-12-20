<script lang="ts" setup>
/**
 * One topic page, `/berlin/techno` (#6994). Its `h1` and intro are the title and description the head
 * carries, so a visitor from a search result reads what the result said.
 */
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import BrowseEvents from '@/components/BrowseEvents.vue'
import { TOPICS, type TopicSlug } from '@/lib/topics'

const props = defineProps<{ topic: TopicSlug }>()

const { t } = useI18n()

const key = computed(() => TOPICS[props.topic].key)
const filters = computed(() => TOPICS[props.topic].filters())
</script>

<template>
  <!-- Keyed: the router keeps this view between two topics, and the list must start over. -->
  <BrowseEvents
    :key="topic"
    :empty="t('topic.empty')"
    :filters="filters"
    :subtitle="t(`pageDescription.${key}`)"
    :title="t(`pageTitle.${key}`)"
    subject="errors.subject.events"
  />
</template>
