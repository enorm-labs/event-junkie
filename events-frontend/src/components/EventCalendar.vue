<script lang="ts" setup>
import type {
  CalendarOptions,
  DatesSetInfo,
  EventClickInfo,
  EventDisplayInfo,
  EventInput,
  EventTextInfo,
  MoreLinkInfo,
  MountInfo,
} from '@fullcalendar/vue3'
import FullCalendar from '@fullcalendar/vue3'
import { computed, onBeforeUnmount, ref, useTemplateRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useFormat } from '@/composables/useFormat'
import { berlinTimeIso, eventLabel, formatLongDate, formatTimeRange, todayIso } from '@/lib/format'
import { isLocale } from '@/i18n/locales'
// v7 ships plugins as subpaths of the framework package; the standalone
// @fullcalendar/daygrid et al. have no v7 release.
import classicThemePlugin from '@fullcalendar/vue3/themes/classic'
import dayGridPlugin from '@fullcalendar/vue3/daygrid'
import listPlugin from '@fullcalendar/vue3/list'
import deLocale from '@fullcalendar/vue3/locales/de'
import enGbLocale from '@fullcalendar/vue3/locales/en-gb'
// v7 no longer bundles its CSS; skeleton, theme and palette are opt-in. The palette is imported
// for its non-colour defaults (dot widths, background-event opacities); every colour it defines
// is overridden in <style> below against our design tokens.
import '@fullcalendar/vue3/skeleton.css'
import '@fullcalendar/vue3/themes/classic/theme.css'
import '@fullcalendar/vue3/themes/classic/palette.css'

interface Props {
  events: EventInput[]
  /** Unset, the calendar opens on its default for the width; a return passes the view it left. */
  initialView?: string
  initialDate?: string
}

const props = defineProps<Props>()

const emit = defineEmits<{
  // Emitted whenever the visible range changes, so the parent can fetch the new window. Inclusive
  // ISO date strings, with the view and its first date for a return to reopen on.
  datesSet: [range: { from: string; to: string; view: string; date: string }]
  // Emitted when an event is clicked, carrying its slug for router navigation.
  eventClick: [slug: string]
  // Emitted when a day's "+N more" or its folded runs are clicked, carrying the day as an ISO date.
  dayClick: [date: string]
}>()

function toIsoDate(date: Date): string {
  const year = date.getFullYear()
  const month = String(date.getMonth() + 1).padStart(2, '0')
  const day = String(date.getDate()).padStart(2, '0')
  return `${year}-${month}-${day}`
}

function viewButton(text: string) {
  return { text, hint: t('calendar.viewHint', { view: text }) }
}

// Focus stays on the button that moved the range, so the new one is announced (#4747). The first
// range is not: the page load reads the heading anyway.
const announcement = ref('')
let firstRange = true

function handleDatesSet(arg: DatesSetInfo) {
  if (firstRange) firstRange = false
  else announcement.value = arg.view.title
  // FullCalendar's `end` is exclusive; the BFF's `to` is inclusive, so step back a day.
  const inclusiveEnd = new Date(arg.end)
  inclusiveEnd.setDate(inclusiveEnd.getDate() - 1)
  emit('datesSet', {
    from: toIsoDate(arg.start),
    to: toIsoDate(inclusiveEnd),
    view: arg.view.type,
    date: toIsoDate(arg.view.currentStart),
  })
}

function handleEventClick(arg: EventClickInfo) {
  arg.jsEvent.preventDefault() // navigate via vue-router instead of following event.url
  const foldDay = arg.event.extendedProps.foldDay as string | undefined
  if (foldDay) return emit('dayClick', foldDay)
  const slug = arg.event.extendedProps.slug as string | undefined
  if (slug) emit('eventClick', slug)
}

/**
 * A month cell clips most titles, so the full label is the element's native `title` tooltip,
 * FullCalendar's own recommendation; shared with EventCard via {@link eventLabel}.
 */
function handleEventDidMount(arg: MountInfo<EventDisplayInfo>) {
  const label = eventLabel(arg.event.title, arg.event.extendedProps.venue as string | undefined)
  // The `~` and the italics are drawn in CSS; the hint says it in words, as EventCard's `title` does.
  const estimated = arg.event.extendedProps.estimated === true
  arg.el.title = estimated ? `${label}\n${t('events.card.assumedHint')}` : label
  if (estimated) appendSrOnly(arg.el, t('events.card.assumedHint'))
  // The pulse below is colour and motion only; the same words EventCard puts behind its dot make
  // the mark exist for a screen reader (WCAG 1.4.1) and give the e2e suite a handle.
  if (arg.el.classList.contains('fc-event-live')) appendSrOnly(arg.el, t('events.card.onNow'))
  // A list row carries what a compact row carries under its title: the time, the venue and the type.
  const time = arg.el.querySelector('.ej-list-time')
  if (time) {
    const meta = [arg.event.extendedProps.venue, formatEventType(arg.event.extendedProps.eventType)]
      .filter(Boolean)
      .map((part) => ` · ${part}`)
      .join('')
    if (meta) time.append(meta)
  }
}

function appendSrOnly(el: HTMLElement, text: string) {
  const span = document.createElement('span')
  span.className = 'sr-only'
  span.textContent = text
  el.append(span)
}

type ClockTime = { hour: number; minute: number }
const clock = ({ hour, minute }: ClockTime) =>
  `${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}`

/**
 * An event's time, `15:00` or `15:00 – 17:20`, as EventRow writes it. FullCalendar's `de` range
 * runs through `Intl`, which adds "Uhr" after a range and not after a single time (#7470).
 */
const eventTime = ({ start, end }: { start: ClockTime; end?: ClockTime | null }) =>
  end ? formatTimeRange(clock(start), clock(end)) : clock(start)

const estimatedTimeClass = (info: EventTextInfo) =>
  info.event.extendedProps.estimated === true ? 'ej-estimated' : undefined

/**
 * "+184 more" opens the events list for that day, not a popover: a popover of 184 titles cannot be read, and the
 * list has posters, filters and paging. FullCalendar opens its popover when this returns nothing, and zooms to the
 * view it names otherwise, so it names the view already on screen, which changes nothing.
 */
function handleMoreLinkClick(arg: { date: Date; view: { type: string } }): string {
  emit('dayClick', toIsoDate(arg.date))
  return arg.view.type
}

/** Tab reaches "+48 more" without its cell, so the name carries the day too (#4746). */
function handleMoreLinkDidMount(arg: MountInfo<MoreLinkInfo>) {
  // It opens a page now, not the popover FullCalendar announces.
  arg.el.removeAttribute('aria-haspopup')
  arg.el.removeAttribute('aria-expanded')
  arg.el.removeAttribute('aria-controls')
  const day = arg.el.closest<HTMLElement>('[data-date]')?.dataset.date
  if (!day) return
  arg.el.setAttribute(
    'aria-label',
    t('calendar.moreOn', {
      more: arg.el.textContent.trim(),
      day: formatLongDate(day, locale.value),
    }),
  )
}

const { t, locale } = useI18n()
const { formatEventType } = useFormat()

// Without a locale FullCalendar formats the title, the weekday header and the times in `en` (#2658).
const CALENDAR_LOCALES = { en: enGbLocale, de: deLocale }

/**
 * Below Tailwind's `md`, seven columns of titles do not fit, so the Week button shows seven days as a
 * day-grouped list (#2693), and the List button, now the same view, goes. jsdom has no `matchMedia` and counts as wide.
 */
const narrowQuery = window.matchMedia?.('(max-width: 767.98px)')
const narrow = ref(narrowQuery?.matches ?? false)
const onNarrowChange = (event: MediaQueryListEvent) => (narrow.value = event.matches)
narrowQuery?.addEventListener('change', onNarrowChange)
onBeforeUnmount(() => narrowQuery?.removeEventListener('change', onNarrowChange))

const GRID_MONTH = 'dayGridMonth'
const GRID_WEEK = 'dayGridWeek'
const LIST_WEEK_NARROW = 'listWeekNarrow'
const weekView = (isNarrow: boolean) => (isNarrow ? LIST_WEEK_NARROW : GRID_WEEK)

const LIST_WEEK = 'listWeek'

/** The view for the width: below `md` the week is a list, so List would repeat Week and is not offered. */
function fit(view: string, isNarrow: boolean): string {
  if (view === GRID_WEEK || view === LIST_WEEK_NARROW) return weekView(isNarrow)
  return view === LIST_WEEK && isNarrow ? LIST_WEEK_NARROW : view
}

/**
 * Below `md` the calendar opens on the week list, not the month: seven 44 px columns cut every
 * title to a few letters (#4657). The Month button stays; only the first view changes.
 */
function firstView(view: string | undefined, isNarrow: boolean): string {
  if (view) return fit(view, isNarrow)
  return isNarrow ? LIST_WEEK_NARROW : GRID_MONTH
}

const calendar = useTemplateRef<InstanceType<typeof FullCalendar>>('calendar')

// The toolbar only names the views; a view already on screen is swapped when the width crosses `md`.
watch(narrow, (isNarrow) => {
  const api = calendar.value?.getApi()
  if (!api) return
  const next = fit(api.view.type, isNarrow)
  if (next !== api.view.type) api.changeView(next)
})

// The grids draw a timed event as a list item too, so the list's row hooks are set per list view.
const LIST_ROW = {
  listDaysClass: 'ej-list',
  listDayHeaderClass: 'ej-list-day',
  listDayHeaderInnerClass: 'ej-list-day-inner',
  listItemEventClass: 'ej-list-row',
  listItemEventInnerClass: 'ej-list-inner',
  listItemEventTimeClass: (info: EventTextInfo) =>
    ['ej-list-time', estimatedTimeClass(info)].filter(Boolean).join(' '),
  listItemEventTitleClass: 'ej-list-title',
}

// FullCalendar is encapsulated here so the rest of the app sees one on-theme component
// (ADR-011). The week is a row of day cells, not a timetable: nearly every event starts between
// 19:00 and 23:00, so a time axis stacks a night into slivers (#1412).
const options = computed<CalendarOptions>(() => ({
  plugins: [classicThemePlugin, dayGridPlugin, listPlugin],
  initialView: firstView(props.initialView, narrow.value),
  initialDate: props.initialDate,
  locale: isLocale(locale.value) ? CALENDAR_LOCALES[locale.value] : enGbLocale,
  eventTimeFormat: eventTime,
  headerToolbar: {
    start: 'prev,next today',
    center: 'title',
    end: narrow.value
      ? `${GRID_MONTH},${LIST_WEEK_NARROW}`
      : `${GRID_MONTH},${GRID_WEEK},${LIST_WEEK}`,
  },
  // v7 has no `buttonText` option and no built-in English labels. A view button with no resolvable
  // text is silently not rendered, so without this block the calendar loses its view switcher.
  // A hint must hold the visible word as a word: the locale's own read "This month" for Today and
  // "Monatsansicht" for Monat (WCAG 2.5.3, #3823). English keeps "Month view", which the e2e tabs select by.
  buttons: {
    today: { text: t('calendar.today'), hint: t('calendar.today') },
    [GRID_MONTH]: viewButton(t('calendar.view.month')),
    [GRID_WEEK]: viewButton(t('calendar.view.week')),
    [LIST_WEEK_NARROW]: viewButton(t('calendar.view.week')),
    [LIST_WEEK]: viewButton(t('calendar.view.list')),
  },
  height: 'auto',
  firstDay: 1, // Monday (Berlin / EU convention)
  // Today is Berlin's day, the clock the live dots run on (`todayIso`), not the visitor's.
  now: () => `${todayIso()}T${berlinTimeIso()}:00`,
  dayCellClass: (info) => (info.isToday ? 'ej-today' : info.isPast ? 'ej-past-day' : undefined),
  dayCellTopInnerClass: (info) => (info.isToday ? 'fc-today-number' : undefined),
  dayHeaderInnerClass: (info) => (info.isToday ? 'fc-today-number' : undefined),
  // A month cell shows four titles without a time or a dot, so each keeps about 18 characters of its cell; the
  // tooltip spells it out. A week column shows fifteen: uncapped, a Saturday of 197 events made the page 5,000 px.
  // The rest of a day is "+N more", which opens the events list for it.
  views: {
    [GRID_MONTH]: {
      dayMaxEvents: 4,
      displayEventTime: false,
      eventClass: 'ej-event ej-month-event',
      eventTitleClass: 'ej-grid-title',
    },
    [GRID_WEEK]: { dayMaxEvents: 15, eventTitleClass: 'ej-grid-title' },
    [LIST_WEEK]: LIST_ROW,
    // Seven days from today, not from Monday: a phone opened on Friday scrolled past four days that were over.
    [LIST_WEEK_NARROW]: { type: 'list', duration: { days: 7 }, ...LIST_ROW },
  },
  moreLinkText: t('calendar.more'), // rendered as `+N <more>`
  // A day's own events take the cell's rows before a run that spans it, so five month-long
  // exhibitions cannot push a night into "+N more" (#4655). The runs fold there instead.
  eventOrder: 'multiDay,start,title',
  // Hooks for the type-scale overrides below; v7 hashes its own class names.
  eventClass: 'ej-event',
  eventTimeClass: estimatedTimeClass,
  listItemEventTimeClass: estimatedTimeClass,
  moreLinkClass: 'ej-event',
  // Every event of one day has a time, stated or estimated, so an untimed row is a run's day, timed or not.
  allDayText: t('calendar.ongoing'),
  toolbarTitleClass: 'ej-title',
  buttonClass: 'ej-button',
  // A club night ending 06:00 is one day's entry, not a two-day bar; a run still on at 09:00 spans.
  nextDayThreshold: '09:00',
  events: props.events,
  datesSet: handleDatesSet,
  eventClick: handleEventClick,
  eventDidMount: handleEventDidMount,
  moreLinkDidMount: handleMoreLinkDidMount,
  moreLinkClick: handleMoreLinkClick,
}))
</script>

<template>
  <div class="event-calendar">
    <FullCalendar ref="calendar" :options="options" />
    <p aria-live="polite" class="sr-only" role="status">{{ announcement }}</p>
  </div>
</template>

<style scoped>
/*
 * Bridge FullCalendar's CSS variables to our shadcn/Tailwind design tokens; they inherit into
 * FullCalendar's DOM below this wrapper, so the calendar follows light/dark mode.
 *
 * v7 namespaced every variable per theme, so this block is keyed to `classic` (--fc-classic-*);
 * the v6 names no longer exist. Every colour the shipped palette varies between light and dark is
 * overridden here, exhaustively: the palette flips on [data-color-scheme=dark], which this app
 * never sets (it toggles `.dark`), so an un-overridden colour would keep its light value.
 */
.event-calendar {
  /*
   * Buttons are outlined, and only the selected view is filled. The theme marks it with a shade of the
   * fill, which read as just another violet; fill against outline needs no colour to tell apart.
   */
  --fc-classic-button: var(--background);
  --fc-classic-button-border: var(--input);
  --fc-classic-button-strong: var(--muted);
  --fc-classic-button-strong-border: var(--input);
  --fc-classic-button-outline: var(--ring);
  --fc-classic-button-foreground: var(--foreground);

  /* primary — events inherit from these by default */
  --fc-classic-primary: var(--primary);
  --fc-classic-primary-foreground: var(--primary-foreground);
  --fc-classic-event: var(--primary);
  --fc-classic-event-contrast: var(--primary-foreground);

  /* calendar content */
  --fc-classic-highlight: color-mix(in oklch, var(--primary) 12%, transparent);
  --fc-classic-today: transparent;
  --fc-classic-now: var(--destructive);

  /* neutral backgrounds */
  --fc-classic-background: var(--background);
  --fc-classic-faint: color-mix(in oklch, var(--muted) 50%, transparent);
  --fc-classic-muted: var(--muted);
  --fc-classic-strong: var(--accent);

  /* neutral foregrounds */
  --fc-classic-foreground: var(--foreground);
  /*
   * `faint-foreground` styles adjacent months' day numbers. Fading `muted-foreground` to 70% alpha
   * put it under 4.5:1 (WCAG 1.4.3, caught by e2e/a11y.spec.ts); "faint" is carried by the cell's
   * `--fc-classic-faint` background instead. Do not reintroduce an alpha here.
   */
  --fc-classic-faint-foreground: var(--muted-foreground);
  --fc-classic-muted-foreground: var(--muted-foreground);

  /* neutral borders */
  --fc-classic-border: var(--border);
  --fc-classic-strong-border: color-mix(in oklch, var(--border) 70%, var(--foreground));

  color: var(--foreground);
}

/*
 * The toolbar's buttons are drawn as `Button` `outline` at its default size (design.instructions.md §5): 32 px tall,
 * `rounded-lg`, medium weight, apart rather than joined. The theme draws side borders only, so all four are set here.
 */
.event-calendar :deep(.ej-button) {
  height: 2rem;
  min-width: 2rem;
  padding: 0 0.625rem;
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  background-color: var(--background);
  font-size: var(--text-body);
  line-height: var(--text-body--line-height);
  font-weight: 500;
}

.event-calendar :deep(.ej-button:not(:disabled):hover) {
  background-color: var(--muted);
}

/* Today is disabled while today is on screen; faded as `Button` fades one. */
.event-calendar :deep(.ej-button:disabled) {
  opacity: 0.5;
}

.event-calendar :deep(:has(> .ej-button)) {
  gap: 0.25rem;
}

/*
 * The view switcher is a tablist, and the selected tab is pressed the way an outline `Button` is: an accent border, a
 * tint and accent text, not a solid fill that out-shouts the calendar. The theme's hover and press rules would unset it.
 */
.event-calendar :deep([role='tab'][aria-selected='true']) {
  position: relative;
  border-color: var(--primary);
  background-color: color-mix(in oklch, var(--primary) 10%, var(--background));
  color: var(--primary);
}

:global(.dark) .event-calendar :deep([role='tab'][aria-selected='true']) {
  background-color: color-mix(in oklch, var(--primary) 20%, var(--background));
}

/*
 * The type scale (design.instructions.md §3), over the classic theme's 11 px chips and 24 / 32 title
 * (#4655). The hooks are our own classes from the options above; v7 hashes its own.
 */
.event-calendar :deep(.ej-event),
.event-calendar :deep(.ej-event *) {
  font-size: var(--text-meta);
  line-height: var(--text-meta--line-height);
}

.event-calendar :deep(.ej-title) {
  font-size: var(--text-section);
  line-height: var(--text-section--line-height);
  white-space: normal;
}

/*
 * The theme keeps the title on one line in a section that never shrinks, so a week across two months was
 * wider than a phone: the page zoomed out, and Back landed at the wrong scroll. The skeleton's
 * `flex-shrink: 0` is `!important` since 7.2.0, so only `!important` overrides it.
 */
.event-calendar :deep(:has(> .ej-title)) {
  flex-shrink: 1 !important;
}

/*
 * Below `md` the toolbar wraps. Left to itself it stacked three rows, the title squeezed 12 px between two rows of
 * buttons; the title goes first on a row of its own, and every button shares the row under it.
 */
@media (max-width: 767.98px) {
  .event-calendar :deep(:has(> * > .ej-title)) {
    flex-wrap: wrap;
    row-gap: 1rem !important; /* the theme's 12 px gap is `!important`, as its flex-shrink is */
  }

  .event-calendar :deep(:has(> .ej-title)) {
    order: -1;
    flex-basis: 100%;
  }
}

/*
 * A list day reads as the compact list does (design.instructions.md §5): the date over a hairline, then rows
 * with the title first and the time, venue and type under it. Nothing is boxed or filled around them.
 */
/* The frame is two levels above the days, on an element with no hook of its own. */
.event-calendar :deep(:has(> * > .ej-list)) {
  border: 0;
}

.event-calendar :deep(.ej-list-day) {
  border: 0;
  border-bottom: 1px solid var(--border);
  background: transparent;
  padding: 1.5rem 0 0.5rem;
  font-size: var(--text-body);
  line-height: var(--text-body--line-height);
  font-weight: 500;
}

.event-calendar :deep(.ej-list-day-inner) {
  padding: 0;
}

.event-calendar :deep(.ej-list-row) {
  border: 0;
  border-bottom: 1px solid var(--border);
  background: transparent;
  padding: 0.75rem 0;
}

.event-calendar :deep(.ej-list-inner) {
  display: flex;
  flex-direction: column;
  gap: 0.125rem;
}

.event-calendar :deep(.ej-list-title) {
  order: -1;
  font-size: var(--text-body);
  line-height: var(--text-body--line-height);
  font-weight: 500;
  white-space: normal;
  overflow-wrap: anywhere;
}

.event-calendar :deep(.ej-list-row:hover .ej-list-title) {
  text-decoration: underline;
  text-underline-offset: 4px;
}

.event-calendar :deep(.ej-list-time) {
  order: 0;
  width: auto;
  max-width: none;
  padding: 0;
  color: var(--muted-foreground);
  font-size: var(--text-meta);
  line-height: var(--text-meta--line-height);
  white-space: normal;
}

/* A month cell's dot takes room its title needs; an event on now keeps it, as a compact row does. */
.event-calendar :deep(.ej-month-event:not(.fc-event-live) > :first-child:empty) {
  display: none;
}

/* A grid title cut at its cell's edge ends in "…": cut mid-letter, "Tischtennisplatte" read as another word (#7468). */
.event-calendar :deep(.ej-grid-title) {
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

/* A row has no dot unless it is on now, as a compact row has none. */
.event-calendar :deep(.ej-list-row:not(.fc-event-live) > :first-child:empty) {
  display: none;
}

.event-calendar :deep(.ej-list-row.fc-event-past .ej-list-title) {
  color: var(--muted-foreground);
}

/* The folded runs' row is a link to the day's list, not an event: no time line, the text link's accent. */
.event-calendar :deep(.ej-fold .ej-list-time) {
  display: none;
}

.event-calendar :deep(.ej-fold .ej-list-title) {
  color: var(--primary);
}

/* An estimated start, written as the cards write it: `~20:00`, in italics. */
.event-calendar :deep(.ej-estimated) {
  font-style: italic;
}

.event-calendar :deep(.ej-estimated)::before {
  content: '~';
}

/*
 * Today is an accent frame and a bold accent number, not a fill: the tint hid the event dots and put
 * primary text under 4.5:1 (#2659). An outline, not a border, so the cell keeps its size.
 */
.event-calendar :deep(.ej-today) {
  outline: 2px solid var(--primary);
  outline-offset: -2px;
}

.event-calendar :deep(.fc-today-number) {
  color: var(--primary);
  font-weight: 700;
}

/* A day that is over steps back, its number and its titles in the secondary colour. */
.event-calendar :deep(.ej-past-day) {
  color: var(--muted-foreground);
}

.event-calendar :deep(.ej-past-day .fc-event-past),
.event-calendar :deep(.ej-past-day .fc-event-past *) {
  color: var(--muted-foreground);
  font-weight: 400;
}

/*
 * A token pair on no fill, not an opacity fade: `muted-foreground` on `muted` is 4.34:1 in light
 * mode (#2659). The hairline keeps a bar a chip; dots have no border width, so they do not change.
 * `:deep` because the class sits on a FullCalendar descendant.
 */
.event-calendar :deep(.fc-event-past) {
  --fc-classic-event: var(--background);
  --fc-classic-event-contrast: var(--muted-foreground);
  border-color: var(--border);
}

/*
 * Today's events pulse like EventCard's live dot, thrown from the dot FullCalendar draws: the
 * event's first child and, being all border around a 0 px box, the only empty one, so
 * `:first-child:empty` is the one stable handle under v7's hashed class names. All-day bars have
 * no dot and match nothing. The ring's containing block is the empty centre, and `inset: -4px`
 * grows it to the dot's edge. Tailwind's `animate-ping`, spelled out because a keyframe cannot be
 * `@apply`ed into a scoped block.
 */
.event-calendar :deep(.fc-event-live > :first-child:empty) {
  position: relative;
}

.event-calendar :deep(.fc-event-live > :first-child:empty)::after {
  content: '';
  position: absolute;
  inset: -4px;
  border-radius: 9999px;
  background-color: var(--fc-event-color);
  opacity: 0.75;
}

@media (prefers-reduced-motion: no-preference) {
  .event-calendar :deep(.fc-event-live > :first-child:empty)::after {
    animation: live-ping 1s cubic-bezier(0, 0, 0.2, 1) infinite;
  }
}

@keyframes live-ping {
  75%,
  100% {
    transform: scale(2);
    opacity: 0;
  }
}
</style>
