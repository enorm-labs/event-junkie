<script lang="ts" setup>
/**
 * The design rules, rendered with the real tokens and components (`/styleguide`, dev builds only).
 *
 * `.github/instructions/design.instructions.md` is the rule; this page shows it. Everything here is
 * the class or component a page uses, so a change to a token shows up here first.
 */
import { Globe, Ticket } from '@lucide/vue'
import BaseBadge from '@/components/BaseBadge.vue'
import BetaMark from '@/components/BetaMark.vue'
import EventCard from '@/components/EventCard.vue'
import EventRow from '@/components/EventRow.vue'
import ListPage from '@/components/ListPage.vue'
import PageSection from '@/components/PageSection.vue'
import OutboundMark from '@/components/OutboundMark.vue'
import PickBadge from '@/components/PickBadge.vue'
import SectionLabel from '@/components/SectionLabel.vue'
import { Button } from '@/components/ui/button'
import {
  CARD_GRID_CLASS,
  CARD_LIST_CLASS,
  CARD_LIST_UNDER_BAR_CLASS,
  PAGE_TITLE_CLASS,
  PANEL_CLASS,
  RESULTS_BAR_CLASS,
  SECTION_STACK_CLASS,
  SECTION_TITLE_CLASS,
  TEXT_LINK_CLASS,
} from '@/lib/utils'
import { eventSummary, venueSummary } from '@/test/fixtures'

const SECTIONS = [
  { id: 'colour', label: 'Colour' },
  { id: 'type', label: 'Type' },
  { id: 'space', label: 'Space' },
  { id: 'lines', label: 'Lines' },
  { id: 'pills', label: 'Pills and buttons' },
  { id: 'events', label: 'Events' },
]

const COLOURS = [
  { token: '--background', swatch: 'bg-background', use: 'The page' },
  { token: '--foreground', swatch: 'bg-foreground', use: 'Body text' },
  { token: '--card', swatch: 'bg-card', use: 'The one raised surface' },
  { token: '--muted', swatch: 'bg-muted', use: 'Hover ground' },
  { token: '--muted-foreground', swatch: 'bg-muted-foreground', use: 'Secondary text' },
  { token: '--primary', swatch: 'bg-primary', use: 'The accent, and the focus ring' },
  { token: '--destructive', swatch: 'bg-destructive', use: 'Sold out, cancelled' },
  { token: '--success', swatch: 'bg-success', use: 'Free' },
  { token: '--border', swatch: 'bg-border', use: 'Every rule and edge' },
]

const POSTERS = [
  { token: 'concert', swatch: 'bg-poster-concert' },
  { token: 'electronic', swatch: 'bg-poster-electronic' },
  { token: 'festival', swatch: 'bg-poster-festival' },
  { token: 'rock', swatch: 'bg-poster-rock' },
  { token: 'roots', swatch: 'bg-poster-roots' },
  { token: 'stage', swatch: 'bg-poster-stage' },
  { token: 'voice', swatch: 'bg-poster-voice' },
  { token: 'words', swatch: 'bg-poster-words' },
]

const TYPE_SCALE = [
  {
    utility: 'text-page',
    size: '30 / 36',
    use: 'h1',
    sample: 'text-page font-bold tracking-tight',
  },
  {
    utility: 'text-section',
    size: '24 / 30',
    use: 'h2',
    sample: 'text-section font-bold tracking-tight',
  },
  { utility: 'text-lede', size: '20 / 28', use: 'A card title, a subtitle', sample: 'text-lede' },
  {
    utility: 'text-card-title',
    size: '17 / 22',
    use: 'A small card title',
    sample: 'text-card-title',
  },
  { utility: 'text-prose', size: '16 / 24', use: 'Reading text', sample: 'text-prose' },
  { utility: 'text-body', size: '14 / 20', use: 'Secondary copy', sample: 'text-body' },
  { utility: 'text-meta', size: '12 / 16', use: 'The smallest live text', sample: 'text-meta' },
]

const RHYTHM = [
  { name: 'space-y-4', px: 16, bar: 'w-4', use: 'A label to its list' },
  { name: 'space-y-6', px: 24, bar: 'w-6', use: 'Listings and prose: header to body' },
  { name: 'space-y-8', px: 32, bar: 'w-8', use: 'Between sections; detail pages' },
  { name: 'space-y-12', px: 48, bar: 'w-12', use: 'Home, the only page with a hero' },
  { name: 'gap-x-8', px: 32, bar: 'w-8', use: 'Card grid, across' },
  { name: 'gap-y-12', px: 48, bar: 'w-12', use: 'Card grid, down' },
]

/** A date [days] from today, so the samples never read as past events. */
function dayFromNow(days: number): string {
  const date = new Date()
  date.setDate(date.getDate() + days)
  return date.toISOString().slice(0, 10)
}

const EVENTS = [
  eventSummary({
    id: 1,
    title: 'Night Shift',
    eventType: 'PARTY',
    eventDate: dayFromNow(1),
    startTime: '23:00:00',
    venue: venueSummary({ id: 1, name: 'Example Club' }),
    genreTags: ['techno', 'house'],
    featured: true,
    pricePresale: 15,
  }),
  eventSummary({
    id: 2,
    title: 'The Quiet Room',
    eventType: 'CONCERT',
    eventDate: dayFromNow(2),
    startTime: '20:00:00',
    venue: venueSummary({ id: 2, name: 'Example Hall' }),
    genreTags: ['folk'],
    soldOut: true,
  }),
  eventSummary({
    id: 3,
    title: 'Open Mic Poetry',
    eventType: 'READING',
    eventDate: dayFromNow(3),
    startTime: '19:30:00',
    venue: venueSummary({ id: 3, name: 'Example Bar' }),
    free: true,
  }),
]
</script>

<template>
  <ListPage
    title="Style guide"
    subtitle="The design rules, drawn with the real tokens and components. Dev builds only."
  >
    <nav class="flex flex-wrap gap-x-4 gap-y-1 text-body" aria-label="Sections">
      <a v-for="s in SECTIONS" :key="s.id" :href="`#${s.id}`" :class="TEXT_LINK_CLASS">
        {{ s.label }}
      </a>
    </nav>

    <div class="space-y-12">
      <section id="colour" class="space-y-4">
        <h2 :class="SECTION_TITLE_CLASS">Colour</h2>
        <p class="text-body text-muted-foreground">
          One accent, and it is violet. Never a hex value or a raw palette utility: neither flips
          with the theme.
        </p>
        <ul class="grid grid-cols-1 gap-x-8 gap-y-3 sm:grid-cols-3">
          <li v-for="c in COLOURS" :key="c.token" class="flex items-center gap-3">
            <span :class="[c.swatch, 'size-10 shrink-0 rounded-md border border-border']" />
            <span class="min-w-0">
              <span class="block font-mono text-meta">{{ c.token }}</span>
              <span class="block text-body text-muted-foreground">{{ c.use }}</span>
            </span>
          </li>
        </ul>
        <SectionLabel as="h3">Poster grounds</SectionLabel>
        <ul class="flex flex-wrap gap-3">
          <li v-for="p in POSTERS" :key="p.token" class="space-y-1">
            <span :class="[p.swatch, 'block h-10 w-16 rounded-md border border-border']" />
            <span class="block font-mono text-meta text-muted-foreground">{{ p.token }}</span>
          </li>
        </ul>
      </section>

      <section id="type" class="space-y-4">
        <h2 :class="SECTION_TITLE_CLASS">Type</h2>
        <p class="text-body text-muted-foreground">
          Seven steps, named for the role. Tailwind's own sizes (<code class="font-mono text-meta"
            >text-sm</code
          >, <code class="font-mono text-meta">text-2xl</code>) fail lint.
        </p>
        <ul :class="CARD_LIST_CLASS">
          <li
            v-for="step in TYPE_SCALE"
            :key="step.utility"
            class="grid grid-cols-1 gap-1 py-3 sm:grid-cols-3 sm:items-baseline sm:gap-4"
          >
            <span class="font-mono text-meta text-muted-foreground">
              {{ step.utility }} · {{ step.size }}
            </span>
            <span :class="[step.sample, 'sm:col-span-2']">{{ step.use }}</span>
          </li>
        </ul>
        <SectionLabel as="h3">Headings</SectionLabel>
        <div class="space-y-3 border-l-2 border-border pl-4">
          <p :class="PAGE_TITLE_CLASS">Page title, h1</p>
          <p :class="SECTION_TITLE_CLASS">Section title, h2</p>
          <SectionLabel as="p">Section label</SectionLabel>
          <p class="text-body text-muted-foreground">
            <code class="font-mono text-meta">SectionLabel</code> is for a section with no other
            heading. Never an eyebrow above an h1.
          </p>
        </div>
      </section>

      <section id="space" class="space-y-4">
        <h2 :class="SECTION_TITLE_CLASS">Space</h2>
        <p class="text-body text-muted-foreground">
          Page shell <code class="font-mono text-meta">p-4 sm:p-8</code>. Reading measure
          <code class="font-mono text-meta">max-w-3xl</code>, listings
          <code class="font-mono text-meta">max-w-5xl</code>.
        </p>
        <ul :class="CARD_LIST_CLASS">
          <li v-for="r in RHYTHM" :key="r.name" class="flex items-center gap-4 py-3">
            <span class="w-24 shrink-0 font-mono text-meta">{{ r.name }}</span>
            <span class="flex w-16 shrink-0 items-center">
              <span :class="[r.bar, 'block h-3 rounded-sm bg-primary']" />
            </span>
            <span class="w-12 shrink-0 font-mono text-meta text-muted-foreground">
              {{ r.px }} px
            </span>
            <span class="text-body text-muted-foreground">{{ r.use }}</span>
          </li>
        </ul>
        <SectionLabel as="h3">A page with two sections</SectionLabel>
        <div class="rounded-md border border-dashed border-border p-4">
          <SectionLabel as="p">Coming up</SectionLabel>
          <div class="flex h-4 items-center bg-primary/10 px-2">
            <span class="font-mono text-meta text-primary">16 px · space-y-4</span>
          </div>
          <ul :class="CARD_LIST_CLASS">
            <li class="py-3 text-body">First row</li>
            <li class="py-3 text-body">Second row</li>
          </ul>
          <div class="flex h-8 items-center bg-primary/10 px-2">
            <span class="font-mono text-meta text-primary">32 px · space-y-8</span>
          </div>
          <SectionLabel as="p">Been there</SectionLabel>
          <div class="flex h-4 items-center bg-primary/10 px-2">
            <span class="font-mono text-meta text-primary">16 px · space-y-4</span>
          </div>
          <ul :class="CARD_LIST_CLASS">
            <li class="py-3 text-body">First row</li>
          </ul>
        </div>
        <SectionLabel as="h3">The same page, built with PageSection</SectionLabel>
        <p class="text-body text-muted-foreground">
          <code class="font-mono text-meta">PageSection</code> sets the 16 px;
          <code class="font-mono text-meta">SECTION_STACK_CLASS</code> sets the 32 px. A page picks
          neither number.
        </p>
        <div :class="[SECTION_STACK_CLASS, 'rounded-md border border-dashed border-border p-4']">
          <PageSection as="h3" title="Coming up">
            <ul :class="CARD_LIST_CLASS">
              <li class="py-3 text-body">First row</li>
              <li class="py-3 text-body">Second row</li>
            </ul>
          </PageSection>
          <PageSection as="h3" title="Been there">
            <template #actions>
              <a href="#space" :class="['text-body', TEXT_LINK_CLASS]">Show all</a>
            </template>
            <ul :class="CARD_LIST_CLASS">
              <li class="py-3 text-body">First row</li>
            </ul>
          </PageSection>
        </div>
      </section>

      <section id="lines" class="space-y-4">
        <h2 :class="SECTION_TITLE_CLASS">Lines</h2>
        <p class="text-body text-muted-foreground">
          Chrome is a hairline rule, not a box. Two rules never sit on top of each other.
        </p>
        <div class="grid grid-cols-1 gap-x-8 gap-y-8 sm:grid-cols-2">
          <div class="space-y-4">
            <SectionLabel as="h3">Under a heading</SectionLabel>
            <p class="font-mono text-meta text-muted-foreground">CARD_LIST_CLASS</p>
            <ul :class="CARD_LIST_CLASS">
              <li class="py-3 text-body">A rule above the first row</li>
              <li class="py-3 text-body">A rule between rows</li>
              <li class="py-3 text-body">A rule below the last row</li>
            </ul>
          </div>
          <div class="space-y-4">
            <SectionLabel as="h3">Under a results bar</SectionLabel>
            <p class="font-mono text-meta text-muted-foreground">
              PANEL_CLASS · RESULTS_BAR_CLASS · CARD_LIST_UNDER_BAR_CLASS
            </p>
            <div class="space-y-3">
              <div :class="PANEL_CLASS">
                <span class="text-body text-muted-foreground">Filter bar</span>
              </div>
              <div :class="RESULTS_BAR_CLASS">
                <span class="text-body text-muted-foreground">3 events found</span>
              </div>
              <ul :class="CARD_LIST_UNDER_BAR_CLASS">
                <li class="py-3 text-body">No second rule above this row</li>
                <li class="py-3 text-body">A rule between rows</li>
              </ul>
            </div>
          </div>
        </div>
      </section>

      <section id="pills" class="space-y-4">
        <h2 :class="SECTION_TITLE_CLASS">Pills and buttons</h2>
        <p class="text-body text-muted-foreground">
          A pill is a state that must stand out, or a small control. Never a plain fact.
        </p>
        <div class="flex flex-wrap items-center gap-3">
          <BaseBadge>outline</BaseBadge>
          <BaseBadge variant="destructive">Cancelled</BaseBadge>
          <BaseBadge variant="primary">primary</BaseBadge>
          <PickBadge />
          <PickBadge small />
        </div>
        <div class="flex flex-wrap items-center gap-6">
          <span class="flex items-center gap-2">
            <BetaMark stamp>beta</BetaMark>
            <span class="font-mono text-meta text-muted-foreground">BetaMark stamp, from sm</span>
          </span>
          <span class="flex items-start gap-2">
            <BetaMark>beta</BetaMark>
            <span class="font-mono text-meta text-muted-foreground"
              >BetaMark, beside the EJ badge</span
            >
          </span>
        </div>
        <div class="flex flex-wrap items-center gap-3">
          <Button>Default</Button>
          <Button variant="outline">Outline</Button>
          <Button variant="secondary">Secondary</Button>
          <Button variant="ghost">Ghost</Button>
          <Button variant="destructive">Destructive</Button>
          <Button variant="link">Link</Button>
        </div>
        <div class="flex flex-wrap items-center gap-3">
          <Button><Ticket aria-hidden="true" />Buy tickets<OutboundMark /></Button>
          <Button variant="outline"><Globe aria-hidden="true" />Event page<OutboundMark /></Button>
          <a href="#pills" :class="[TEXT_LINK_CLASS, 'inline-flex items-center gap-1 text-body']"
            >Directions<OutboundMark
          /></a>
          <span class="font-mono text-meta text-muted-foreground"
            >OutboundMark: the link leaves the site</span
          >
        </div>
        <div class="flex flex-wrap items-center gap-3">
          <Button size="sm">Small</Button>
          <Button size="sm" variant="outline">Small outline</Button>
          <Button size="sm" variant="outline" disabled>Disabled</Button>
        </div>
      </section>

      <section id="events" class="space-y-8">
        <div class="space-y-4">
          <h2 :class="SECTION_TITLE_CLASS">Events</h2>
          <p class="text-body text-muted-foreground">
            Sample data. The compact view is the one list without posters.
          </p>
          <SectionLabel as="h3">Compact rows</SectionLabel>
          <div :class="CARD_LIST_CLASS">
            <EventRow v-for="e in EVENTS" :key="e.id" :event="e" as="h4" marks-pick />
          </div>
        </div>
        <div class="space-y-4">
          <SectionLabel as="h3">Cards</SectionLabel>
          <div :class="CARD_GRID_CLASS">
            <EventCard v-for="e in EVENTS.slice(0, 2)" :key="e.id" :event="e" as="h4" />
          </div>
        </div>
      </section>
    </div>
  </ListPage>
</template>
