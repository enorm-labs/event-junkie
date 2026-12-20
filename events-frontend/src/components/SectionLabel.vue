<script lang="ts" setup>
// Uppercase, letter-spaced "eyebrow" label for section headings, in Geist rather than the mono,
// which read as a typewriter at heading size (docs/BRANDING.md §5.6). Renders an <h2> by default; override `as`
// to keep the right heading level (or use a non-heading element) in a given context.
withDefaults(defineProps<{ as?: string }>(), { as: 'h2' })
</script>

<template>
  <component
    :is="as"
    class="font-sans text-body font-bold tracking-widest text-muted-foreground uppercase"
  >
    <slot />
  </component>
</template>
