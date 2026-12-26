<script lang="ts" setup>
import { computed, useTemplateRef, watch } from 'vue'
import { RouterLink } from 'vue-router'
import type { EventPage } from '@/api/types'
import { Button } from '@/components/ui/button'
import type { ImageSource } from '@/api/types'

import ActionStatusLine from '@/components/ActionStatusLine.vue'
import CachedImage from '@/components/CachedImage.vue'
import CreditLine from '@/components/CreditLine.vue'
import ErrorLine from '@/components/ErrorLine.vue'
import EventCard from '@/components/EventCard.vue'
import EventRow from '@/components/EventRow.vue'
import FollowButton from '@/components/FollowButton.vue'
import PageSection from '@/components/PageSection.vue'
import ShareMenu from '@/components/ShareMenu.vue'
import type { FollowKind } from '@/api/account'
import ReportProblem from '@/components/ReportProblem.vue'
import { useActionStatus } from '@/composables/useActionStatus'
import { useCompactView } from '@/composables/useCompactView'
import SectionLabel from '@/components/SectionLabel.vue'
import type { ChosenDescription } from '@/lib/description'
import type { ImageCredit } from '@/lib/imageCredit'
import type { PastEvents } from '@/composables/usePastEvents'
import { CARD_GRID_CLASS, CARD_LIST_CLASS, PAGE_TITLE_CLASS } from '@/lib/utils'
import { useLocalePath } from '@/composables/useLocalePath'
import { useI18n } from 'vue-i18n'
import { canonicalUrl } from '@/lib/seo'
import type { Locale } from '@/i18n/locales'

/**
 * Presentational shell shared by the artist, venue and promoter detail pages: the loading /
 * not-found / error scaffold, the hero header, the description and both event feeds. Slots: `meta`
 * for entity-specific header metadata under the name, `description-credit` for a line under the
 * description, default for content between the description and the events feed.
 */
const props = defineProps<{
  /** Entity kind label, e.g. "Artist" — for the not-found heading. */
  kind: string
  /** Entity fetch state (from `useAsync`). */
  loading: boolean
  retrying?: boolean
  error: string | null
  notFound: boolean
  /** Whether the entity has loaded — guards the content branch. */
  ready: boolean
  /** Copy shown under the "<kind> not found" heading. */
  notFoundText: string
  /** Resolved entity display fields. */
  name?: string | null
  imageUrl?: string | null
  imageSources?: ImageSource[] | null
  intrinsicWidth?: number | null
  intrinsicHeight?: number | null
  /** Who to credit for the image, or null where it carries no credit (#1275). */
  credit?: ImageCredit | null
  /** `logo` draws the picture whole on a light plate, with the credit under it: a promoter's picture is its logo (#5177). */
  imageFit?: 'cover' | 'logo'
  /** The description in the visitor's language where one exists (`descriptionFor`). */
  description?: ChosenDescription | null
  /** Upcoming-events feed state (from `useEventSearch`). */
  events: EventPage | null
  eventsLoading: boolean
  eventsRetrying?: boolean
  eventsError: string | null
  /** Copy shown when the events feed is empty. */
  emptyText: string
  /**
   * The past-events pager (`usePastEvents`). The section appears only once it has events, so the
   * first page needs no loading or error state.
   */
  past?: PastEvents | null
  /** What the Follow button follows (#3889); no button without both. */
  followKind?: FollowKind
  followSlug?: string
  /** The page's path without the locale, for the Share menu. */
  pagePath?: string
}>()

// The document title is not set here: each detail view owns its page meta, because the
// description and image come from its entity (lib/pageMeta.ts, `usePageMeta` in each view).

const localePath = useLocalePath()

const pastEvents = computed(() => props.past?.events ?? [])

const { t, locale } = useI18n()

const shareUrl = computed(() =>
  props.pagePath ? canonicalUrl(locale.value as Locale, props.pagePath) : null,
)
const shareMenu = useTemplateRef<{ focus: () => void }>('shareMenu')
const reportProblem = useTemplateRef<{ focus: () => void }>('reportProblem')
const {
  status: shareStatus,
  write: writeStatus,
  returnFocus,
} = useActionStatus({
  share: () => shareMenu.value?.focus(),
  report: () => reportProblem.value?.focus(),
})
// The view stays mounted from one slug to the next, so a thanks would stay with the page it left (#6875).
watch(
  () => props.pagePath,
  () => {
    shareStatus.value = ''
  },
)
// The compact view is a global display preference — see `useCompactView`.
const { compact } = useCompactView()
</script>

<template>
  <!-- The listings' width, so the page starts where the header does (#2828). The profile keeps the
       reading measure in a left-aligned column, 704 px as `max-w-3xl` less `sm:p-8` gives an event
       page, and the events take the width. -->
  <main class="mx-auto max-w-5xl space-y-8 p-4 sm:p-8">
    <p v-if="loading" class="text-body text-muted-foreground">
      {{ retrying ? t('errors.retrying') : t('common.states.loading') }}
    </p>

    <div v-else-if="notFound" class="space-y-3">
      <!-- Interpolated rather than concatenated: German puts the negation last ("Location nicht
           gefunden"), so the two halves cannot be separate strings. -->
      <h1 :class="PAGE_TITLE_CLASS">
        {{ t('detail.notFoundHeading', { kind }) }}
      </h1>
      <p class="text-body text-muted-foreground">{{ notFoundText }}</p>
      <Button as-child variant="outline">
        <RouterLink :to="localePath('/events')">{{ t('common.actions.browseEvents') }}</RouterLink>
      </Button>
    </div>

    <ErrorLine v-else-if="error">{{ error }}</ErrorLine>

    <template v-else-if="ready">
      <div class="max-w-176 space-y-8" data-testid="detail-profile">
        <!--
        The same three lengths as the event poster, the same column: 704 px in the profile column,
        the viewport less its padding below that; `sizes` tracks the column and `<main>`. The
        wrapper carries the border and positions the credit, because `CachedImage` renders a
        `display: contents` <picture>; the image is `block` so no inline descender opens a gap under
        it. `priority` because this is the LCP element (#1207). `max-h-140` is what makes
        `object-cover` do anything: 560 px sits above the tallest landscape image of the 43, so 39
        render unchanged and the 4 taller ones crop to the same weight.
      -->
        <div v-if="imageUrl && imageFit !== 'logo'" class="relative border border-border">
          <CachedImage
            :src="imageUrl"
            :sources="imageSources"
            :intrinsic-width="intrinsicWidth"
            :intrinsic-height="intrinsicHeight"
            :alt="name ?? ''"
            priority
            sizes="(min-width: 768px) 704px, (min-width: 640px) calc(100vw - 4rem), calc(100vw - 2rem)"
            img-class="block max-h-140 w-full object-cover"
          />
          <CreditLine v-if="credit" :credit="credit" kind="photo" overlay />
        </div>
        <!-- A logo whole, never cropped, on the plate it was drawn for (#5177). -->
        <div v-else-if="imageUrl" class="space-y-2">
          <div class="inline-flex border border-border bg-logo-plate p-4">
            <CachedImage
              :src="imageUrl"
              :sources="imageSources"
              :intrinsic-width="intrinsicWidth"
              :intrinsic-height="intrinsicHeight"
              :alt="name ?? ''"
              priority
              sizes="320px"
              img-class="block h-auto max-h-24 w-auto max-w-full object-contain sm:max-w-80"
            />
          </div>
          <CreditLine v-if="credit" :credit="credit" kind="logo" />
        </div>

        <!-- 24 px from the buttons to the description, not the 32 px between sections: the
             description belongs with the name. -->
        <div class="space-y-6">
          <!-- No picture, no placeholder: here the name is the content, and a full-width 3:2 void
             would push it off the screen (#811 draws one on a card). -->
          <!-- Two groups, the name with its actions and the facts below them, so the facts do not
               read as part of the button row. A flex gap, because an empty meta group is hidden. -->
          <header class="flex flex-col gap-6">
            <div class="space-y-3">
              <!-- A word under the name, such as a promoter's kind: below the title, never an eyebrow above it. -->
              <div class="space-y-1">
                <h1 :class="PAGE_TITLE_CLASS">{{ name }}</h1>
                <slot name="subtitle" />
              </div>
              <div>
                <!-- Follow, Share, then Report: the event page's order (#5291, #5605). -->
                <div class="flex flex-wrap items-start gap-3">
                  <FollowButton
                    v-if="followKind && followSlug"
                    :kind="followKind"
                    :name="name ?? undefined"
                    :slug="followSlug"
                  />
                  <ShareMenu
                    v-if="shareUrl"
                    ref="shareMenu"
                    :status="shareStatus"
                    :title="name"
                    :url="shareUrl"
                    @update:status="writeStatus($event, 'share')"
                  />
                  <ReportProblem
                    v-if="followKind && followSlug && name"
                    ref="reportProblem"
                    :status="shareStatus"
                    :kind="`${followKind}s`"
                    :slug="followSlug"
                    :title="name"
                    @update:status="writeStatus($event, 'report')"
                  />
                </div>
                <ActionStatusLine
                  v-model="shareStatus"
                  :class="shareStatus && 'mt-2'"
                  @close="returnFocus"
                />
              </div>
            </div>
            <div class="space-y-4 empty:hidden">
              <slot name="meta" />
            </div>
          </header>

          <div v-if="description?.text" class="space-y-2">
            <p
              :lang="description.lang ?? undefined"
              class="text-prose wrap-anywhere whitespace-pre-line text-foreground/90"
            >
              {{ description.text }}
            </p>
            <slot name="description-credit" />
          </div>
        </div>

        <slot />
      </div>

      <!-- `upcoming` replaces the list for an entity whose events we do not import (#2766). -->
      <slot name="upcoming">
        <PageSection :title="t('common.upcomingEvents')">
          <p v-if="eventsLoading" class="text-body text-muted-foreground">
            {{ eventsRetrying ? t('errors.retrying') : t('common.states.loading') }}
          </p>
          <ErrorLine v-else-if="eventsError">{{ eventsError }}</ErrorLine>
          <p v-else-if="!events?.content?.length" class="text-body text-muted-foreground">
            {{ emptyText }}
          </p>
          <div v-else-if="compact" :class="CARD_LIST_CLASS">
            <EventRow v-for="event in events.content" :key="event.slug" :event="event" />
          </div>
          <div v-else :class="CARD_GRID_CLASS">
            <EventCard v-for="event in events.content" :key="event.slug" :event="event" />
          </div>
        </PageSection>
      </slot>

      <!-- Lists derived from the events above, such as a promoter's regulars (#7373). -->
      <slot name="related" />

      <!-- Collapsed and content-gated: history must not bury the forecast, and the depth
           caveat on an empty list would read as an excuse. -->
      <details v-if="past && pastEvents.length">
        <summary class="cursor-pointer">
          <SectionLabel as="span">
            {{ t('common.pastEventsCount', { count: past.count }) }}
          </SectionLabel>
        </summary>
        <p class="pt-3 text-body text-muted-foreground">{{ t('common.pastEventsNote') }}</p>
        <div v-if="compact" :class="[CARD_LIST_CLASS, 'mt-3']">
          <EventRow v-for="event in pastEvents" :key="event.slug" :event="event" />
        </div>
        <div v-else :class="[CARD_GRID_CLASS, 'pt-3']">
          <EventCard v-for="event in pastEvents" :key="event.slug" :event="event" />
        </div>
        <!-- A failed page keeps what is shown and the button, so the visitor can try again. -->
        <ErrorLine v-if="past.error" class="pt-3">{{ past.error }}</ErrorLine>
        <Button
          v-if="past.hasMore"
          :disabled="past.loadingMore"
          class="mt-3"
          data-testid="past-show-more"
          type="button"
          variant="outline"
          @click="past.loadMore"
        >
          {{ t('common.actions.showMore') }}
        </Button>
      </details>
    </template>
  </main>
</template>
