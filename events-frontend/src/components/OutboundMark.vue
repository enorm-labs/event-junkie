<script lang="ts" setup>
/**
 * The mark after a link or button that leaves the site, the same on every one: the eye learns it once. A leading icon
 * says what the link is, so this one only says where it goes. Hidden from a screen reader, because a link names the
 * outside site itself where that matters.
 */
import { ArrowUpRight } from '@lucide/vue'
</script>

<template>
  <ArrowUpRight aria-hidden="true" class="size-3.5 shrink-0" data-outbound />
</template>
