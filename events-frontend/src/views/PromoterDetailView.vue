<script lang="ts" setup>
import { computed, watch } from 'vue'
import BaseDetailView from '@/components/BaseDetailView.vue'
import DetailLinks, { type DetailLink } from '@/components/DetailLinks.vue'
import RegularsList from '@/components/RegularsList.vue'
import { serviceIcons } from '@/lib/serviceIcons'
import { useDetailPage } from '@/composables/useDetailPage'
import { useLocalePath } from '@/composables/useLocalePath'
import { usePromoter } from '@/composables/usePromoter'
import { useRegulars } from '@/composables/useRegulars'
import { promoterPageMeta } from '@/lib/pageMeta'
import { promoterKindKey } from '@/lib/promoterKinds'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const localePath = useLocalePath()

const { entity: promoter, detail } = useDetailPage('promoter', usePromoter, promoterPageMeta)

// Derived from shared nights (#7373), once the page knows its canonical slug. A failure or an
// empty answer leaves no trace.
const { data: regularsData, run: loadRegulars } = useRegulars(
  'promoter',
  () => promoter.value?.slug ?? '',
)
const regulars = computed(() => (Array.isArray(regularsData.value) ? regularsData.value : []))
watch(
  () => promoter.value?.slug,
  (slug) => {
    if (slug) void loadRegulars()
  },
  { immediate: true },
)

const kindLabel = computed(() => {
  const key = promoterKindKey(promoter.value?.kind)
  return key ? t(key) : null
})

// The kind lists every promoter of that kind, as a venue's type lists its venues (#5091).
const kindLink = computed(() =>
  kindLabel.value
    ? { path: localePath('/promoters'), query: { kind: promoter.value?.kind } }
    : null,
)

// "Instagram" is a brand name, so it stays the same in both locales.
const links = computed(() =>
  [
    {
      label: t('common.actions.website'),
      icon: serviceIcons.website,
      url: promoter.value?.websiteUrl,
    },
    { label: 'Instagram', icon: serviceIcons.instagram, url: promoter.value?.instagramUrl },
  ].filter((link): link is DetailLink & typeof link => Boolean(link.url)),
)
</script>

<template>
  <BaseDetailView v-bind="detail" image-fit="logo">
    <template #subtitle>
      <p
        v-if="kindLabel && kindLink"
        class="text-body text-muted-foreground"
        data-testid="promoter-kind"
      >
        <RouterLink :to="kindLink" class="underline-offset-4 hover:text-foreground hover:underline">
          {{ kindLabel }}
        </RouterLink>
      </p>
    </template>

    <!-- 24 px under the description, not 32: the links belong to it. The venue page's shape. -->
    <DetailLinks :links="links" class="-mt-2" />

    <template #related>
      <RegularsList
        :title="t('detail.regulars.ofPromoter')"
        :regulars="regulars"
        base-path="/artists"
      />
    </template>
  </BaseDetailView>
</template>
