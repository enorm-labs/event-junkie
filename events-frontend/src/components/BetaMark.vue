<script lang="ts" setup>
/**
 * The `beta` marker beside the logo, in the logo's two forms (BRANDING §5.11). Beside the EJ badge it is a mono
 * superscript: the badge is already a tilted stamp, and a second one beside it would compete. From `sm`, beside the
 * flat wordmark, `stamp` frames and tilts it the way the badge is tilted. The link around it is the caller's.
 */
withDefaults(defineProps<{ stamp?: boolean }>(), { stamp: false })
</script>

<template>
  <span
    :class="[
      'block font-mono text-meta font-medium tracking-eyebrow text-primary uppercase',
      stamp &&
        'sm:-rotate-3 sm:border sm:border-primary sm:px-1 sm:py-px sm:leading-none sm:font-semibold',
    ]"
  >
    <slot />
  </span>
</template>
