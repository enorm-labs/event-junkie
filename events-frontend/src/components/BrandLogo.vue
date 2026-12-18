<script lang="ts" setup>
import EjBadge from '@/components/EjBadge.vue'
// Brand lockup. Badge and wordmark are never shown together: they are the same two letters, so
// together they are tautological. Splitting them across `sm` also solves a constraint that already
// exists — the header packs a lockup, a beta badge, four nav links and two icon controls, and at
// ~390px that row overflowed (guarded by `header nav fits its viewport` in e2e/smoke.spec.ts). The
// badge is narrower than the wordmark, which is what mobile can afford.
// See docs/BRANDING.md §4b.

withDefaults(
  defineProps<{
    /**
     * Wordmark at every width, and no badge. The header swaps the two at `sm`; the footer stacks its
     * columns and has the room, so it takes the wordmark throughout — a badge on its own there would
     * just read as a stray icon.
     */
    alwaysShowWordmark?: boolean
  }>(),
  { alwaysShowWordmark: false },
)
</script>

<template>
  <span class="inline-flex items-center gap-2">
    <!-- Below `sm` only, at the icon buttons' 32px. Hidden from `sm` up, where the wordmark takes over. -->
    <EjBadge v-if="!alwaysShowWordmark" class="h-8 shrink-0 sm:hidden" />
    <!-- Stays in the a11y tree at every width (sr-only when the badge is showing), so the link's
         accessible name is always "Event Junkie". -->
    <!-- Uppercase via CSS rather than in the markup, so the DOM text stays "Event Junkie" and the
         link's accessible name is read naturally rather than spelled out. No `tracking` utility: the
         default is what the club stamp's own wordmark is set at, and `tracking-tight` was a
         lowercase setting that cramps caps. Never wraps: a header row out of room folded it onto two
         lines instead of overflowing, which the overflow guard could not see (#2357). -->
    <!-- The stamp family (BRANDING.md §4b): a single-rule square frame in the text's own ink, at the
         family's -2.5° tilt, so the wordmark reads as the hero stamp's clean sibling. One ink: no
         part of a logo takes the accent colour. The frame sits on the inner span because
         `not-sr-only` resets padding to 0, which pressed the frame against the letters. -->
    <!-- eslint-disable vue/no-restricted-class -- the wordmark is a logo, set outside the type scale -->
    <span
      :class="alwaysShowWordmark ? '' : 'sr-only sm:not-sr-only'"
      class="font-wordmark text-base leading-none font-bold whitespace-nowrap text-foreground uppercase"
    >
      <!-- eslint-enable vue/no-restricted-class -->
      <span class="inline-block rotate-stamp border-2 border-current px-1.5 py-1"
        >Event Junkie</span
      >
    </span>
  </span>
</template>
