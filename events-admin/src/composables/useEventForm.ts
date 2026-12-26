import { computed, ref, watch } from 'vue'

import {
  type AdminEvent,
  type EventArtist,
  type EventFeatures,
  type EventStatus,
  type EventType,
  fetchEvent,
  fetchEventFeatures,
  EVENT_FEATURES,
  EVENT_TYPES,
  MOVED_STATUSES,
  setEventFeatures,
  SPOKEN_LANGUAGES,
  setTimetable,
  type TimetableSlot,
  toEventRequest,
  unpinField,
  updateEvent,
} from '@/api/events'
import { fetchNames, type NameKind, type NamedRow } from '@/api/names'
import { addDays, daysBetween, fromBerlinLocal, toBerlinLocal } from '@/lib/berlinTime'
import { errorText } from '@/lib/errorText'
import { useAction } from '@/composables/useAction'

/**
 * An act's set as the editor holds it: the night it is on, counted from the event date, and
 * Berlin `HH:mm`, or '' for none.
 */
export type SetTimes = { day: number; start: string; end: string }

const NO_TIMES: SetTimes = { day: 0, start: '', end: '' }

/** The last night a set may name on an event with no end date, as the importer allows it. */
const UNDATED_LAST_NIGHT = 2

/** An instant as Berlin `HH:mm`, or '' for none. */
function clockOf(instant: string | null | undefined): string {
  return toBerlinLocal(instant).slice(11)
}

/**
 * The night of [setStart], counted from the event date: the importer's rule backwards. A start
 * before the doors or start of the event, or before 06:00 with neither, belongs to the evening before.
 */
function nightOf(setStart: string, loaded: AdminEvent): number {
  const local = toBerlinLocal(setStart)
  const dayBreak = (loaded.doorsTime ?? loaded.startTime ?? '06:00').slice(0, 5)
  const date = local.slice(0, 10)
  const evening = local.slice(11) < dayBreak ? addDays(date, -1) : date
  return Math.max(0, daysBetween(loaded.eventDate, evening))
}

const weekday = new Intl.DateTimeFormat('en-GB', { weekday: 'short', timeZone: 'UTC' })

/** `Sat 2026-12-26` for a `YYYY-MM-DD` [date]: the evening a night starts on. */
function nightLabel(date: string): string {
  return `${weekday.format(Date.parse(`${date}T00:00:00Z`))} ${date}`
}

function setTimesOf(artist: AdminEvent['artists'][number], loaded: AdminEvent): SetTimes {
  if (!artist.setStart) return { ...NO_TIMES, end: clockOf(artist.setEnd) }
  return {
    day: nightOf(artist.setStart, loaded),
    start: clockOf(artist.setStart),
    end: clockOf(artist.setEnd),
  }
}

/**
 * The event editor's state: the load of [eventId], the fields as typed, and the writes that save
 * or unpin them. [onSaved] gets the event the last save answered.
 */
export function useEventForm(eventId: () => number | null, onSaved: (event: AdminEvent) => void) {
  const event = ref<AdminEvent | null>(null)
  const eventType = ref<EventType>('OTHER')
  const status = ref<EventStatus>('SCHEDULED')
  /** Where a moved show went, and its new ISO date, as typed; '' is none. */
  const relocatedTo = ref('')
  const relocatedOn = ref('')
  const moved = computed(() => MOVED_STATUSES.includes(status.value))
  const genre = ref('')
  /** The spoken-language codes the checkboxes hold, and as the editor showed them. */
  const spokenLanguages = ref<string[]>([])
  const shownSpokenLanguages = ref<string[]>([])
  /** The extra types the checkboxes hold, and as the editor showed them (#6753). */
  const extraEventTypes = ref<EventType[]>([])
  const shownExtraEventTypes = ref<EventType[]>([])
  const subtitle = ref('')
  const description = ref('')
  const lineup = ref<EventArtist[]>([])
  /** Each act's set as typed, and as the editor showed it. */
  const times = ref<Record<number, SetTimes>>({})
  const shownTimes = ref<Record<number, SetTimes>>({})
  /** Each act's stage as typed; '' is none. */
  const stages = ref<Record<number, string>>({})
  /** Each act's `b2b` slot as chosen, and as the editor showed it; null is a solo set (#6080). */
  const b2b = ref<Record<number, number | null>>({})
  const shownB2b = ref<Record<number, number | null>>({})
  const promoterIds = ref<number[]>([])
  /** The festival the select holds, or null for none. */
  const festivalId = ref<number | null>(null)
  /** A failed festival read hides the select, and the save then leaves the link alone. */
  const festivalsFailed = ref(false)
  /** "Our pick until" as Berlin time, `YYYY-MM-DDTHH:mm`, and as the editor showed it; '' is no pick. */
  const pickUntil = ref('')
  const shownPickUntil = ref('')
  /** The features as the importer answered them, and the slugs the checkboxes hold. */
  const storedFeatures = ref<EventFeatures | null>(null)
  const features = ref<string[]>([])
  /** A failed features read leaves the rest of the editor usable. */
  const featuresError = ref<string | null>(null)
  /** Names by id, per kind. The event answer carries ids only. */
  const names = ref<Record<NameKind, Map<number, NamedRow | null>>>({
    artists: new Map(),
    promoters: new Map(),
  })
  const loading = ref(false)
  const error = ref<string | null>(null)

  const lineupIds = computed(() => lineup.value.map((artist) => artist.artistId))

  /**
   * The lineup to save. An untouched stage goes back as stored, so it pins nothing; a typed one is trimmed, and blank is null.
   * A slot goes out only where the choice changed; left out, the importer keeps the stored one.
   */
  function lineupToSave(): EventArtist[] {
    return lineup.value.map((artist) => {
      const typed = stages.value[artist.artistId] ?? ''
      const stage = typed === (artist.stage ?? '') ? artist.stage : typed.trim() || null
      const slot = b2b.value[artist.artistId] ?? null
      const slotChanged = slot !== (shownB2b.value[artist.artistId] ?? null)
      return { ...artist, stage, ...(slotChanged ? { slot } : {}) }
    })
  }

  const timetableChanged = computed(() =>
    lineupIds.value.some((id) => {
      const typed = times.value[id] ?? NO_TIMES
      const shown = shownTimes.value[id] ?? NO_TIMES
      return typed.day !== shown.day || typed.start !== shown.start || typed.end !== shown.end
    }),
  )

  /**
   * The nights a set can be on, labelled by date, or none when the event has one night. Without an
   * end date, only when a stored set is on a later night already.
   */
  const nights = computed(() => {
    const loaded = event.value
    if (!loaded) return []
    const last = loaded.endDate
      ? Math.max(0, daysBetween(loaded.eventDate, loaded.endDate))
      : UNDATED_LAST_NIGHT
    const later = Object.values(shownTimes.value).some((shown) => shown.day > 0)
    if (last === 0 || (!loaded.endDate && !later)) return []
    return Array.from({ length: last + 1 }, (_, day) => nightLabel(addDays(loaded.eventDate, day)))
  })

  /** The slots to send, or an error naming the first act with an end but no start. */
  function timetableSlots(): TimetableSlot[] {
    return lineupIds.value.flatMap((artistId) => {
      const { day, start, end } = times.value[artistId] ?? NO_TIMES
      if (start === '' && end !== '') {
        throw new Error(`${nameOf('artists', artistId)}: a set with an end needs a start.`)
      }
      if (start === '') return []
      // Day 0 is the importer's default, so an importer older than `day` (#7390) takes the slot.
      return [{ artistId, ...(day > 0 ? { day } : {}), start, end: end === '' ? null : end }]
    })
  }

  const featuresChanged = computed(() => {
    const stored = storedFeatures.value?.features.map((entry) => entry.feature) ?? []
    return (
      storedFeatures.value !== null &&
      (stored.length !== features.value.length ||
        stored.some((slug) => !features.value.includes(slug)))
    )
  })

  function showFeatures(loaded: EventFeatures) {
    storedFeatures.value = loaded
    features.value = loaded.features.map((entry) => entry.feature)
  }

  async function loadFeatures(id: number) {
    featuresError.value = null
    try {
      showFeatures(await fetchEventFeatures(id))
    } catch (e) {
      featuresError.value = errorText(e)
    }
  }

  function show(loaded: AdminEvent) {
    event.value = loaded
    eventType.value = loaded.eventType
    status.value = loaded.status
    relocatedTo.value = loaded.relocatedTo ?? ''
    relocatedOn.value = loaded.relocatedOn ?? ''
    genre.value = loaded.genre ?? ''
    // A fixture or an importer older than #6707 answers without the field.
    shownSpokenLanguages.value = [...(loaded.spokenLanguages ?? [])]
    spokenLanguages.value = [...shownSpokenLanguages.value]
    shownExtraEventTypes.value = [...(loaded.extraEventTypes ?? [])]
    extraEventTypes.value = [...shownExtraEventTypes.value]
    subtitle.value = loaded.subtitle ?? ''
    description.value = loaded.description ?? ''
    lineup.value = [...loaded.artists]
      .sort((a, b) => a.billingOrder - b.billingOrder)
      .map(({ artistId, role, billingOrder, stage }) => ({ artistId, role, billingOrder, stage }))
    const loadedTimes = Object.fromEntries(
      loaded.artists.map((artist) => [artist.artistId, setTimesOf(artist, loaded)]),
    )
    times.value = structuredClone(loadedTimes)
    stages.value = Object.fromEntries(
      loaded.artists.map((artist) => [artist.artistId, artist.stage ?? '']),
    )
    shownB2b.value = Object.fromEntries(
      loaded.artists.map((artist) => [artist.artistId, artist.slot ?? null]),
    )
    b2b.value = { ...shownB2b.value }
    shownTimes.value = loadedTimes
    promoterIds.value = [...loaded.promoterIds]
    festivalId.value = loaded.festivalId ?? null
    pickUntil.value = toBerlinLocal(loaded.featuredUntil)
    shownPickUntil.value = pickUntil.value
    void loadNames('artists', lineupIds.value)
    void loadNames('promoters', promoterIds.value)
  }

  async function loadNames(kind: NameKind, ids: number[]) {
    const missing = ids.filter((id) => !names.value[kind].has(id))
    if (missing.length === 0) return
    for (const [id, row] of await fetchNames(kind, missing)) names.value[kind].set(id, row)
  }

  function nameOf(kind: NameKind, id: number): string {
    const known = names.value[kind]
    if (!known.has(id)) return `#${id}`
    return known.get(id)?.name ?? `#${id} (not found)`
  }

  function addPromoter(row: NamedRow) {
    names.value.promoters.set(row.id, row)
    promoterIds.value.push(row.id)
  }

  function removePromoter(id: number) {
    promoterIds.value = promoterIds.value.filter((promoterId) => promoterId !== id)
  }

  const { busy, run } = useAction(error)

  watch(
    eventId,
    async (id) => {
      event.value = null
      storedFeatures.value = null
      error.value = null
      if (id === null) return
      loading.value = true
      try {
        void loadFeatures(id)
        show(await fetchEvent(id))
      } catch (e) {
        error.value = errorText(e)
      } finally {
        loading.value = false
      }
    },
    { immediate: true },
  )

  /** The pick to send: left out when untouched, so the stored instant keeps its seconds. */
  function pickEdit(): { featuredUntil?: string | null } {
    if (pickUntil.value === shownPickUntil.value) return {}
    return { featuredUntil: pickUntil.value === '' ? null : fromBerlinLocal(pickUntil.value) }
  }

  /**
   * The spoken languages in the stored order, sent only when the set changed: left out, the importer keeps
   * the stored ones, and one that predates the field refuses it.
   */
  function spokenLanguagesEdit(): { spokenLanguages?: string[] } {
    const picked = SPOKEN_LANGUAGES.filter((code) => spokenLanguages.value.includes(code))
    const shown = SPOKEN_LANGUAGES.filter((code) => shownSpokenLanguages.value.includes(code))
    return picked.join() === shown.join() ? {} : { spokenLanguages: picked }
  }

  /**
   * The extra types in the stored order and without the primary type, sent only when the set changed: left out,
   * the importer keeps the stored ones, and drops one that became the primary type.
   */
  function extraEventTypesEdit(): { extraEventTypes?: EventType[] } {
    const extras = (set: EventType[]) =>
      EVENT_TYPES.filter((type) => type !== eventType.value && set.includes(type))
    const picked = extras(extraEventTypes.value)
    return picked.join() === extras(shownExtraEventTypes.value).join()
      ? {}
      : { extraEventTypes: picked }
  }

  /** The destination and new date, sent only when the operator changed them, so an unchanged move pins nothing. */
  function relocationEdit(current: AdminEvent): { relocatedTo?: string; relocatedOn?: string } {
    return {
      ...(relocatedTo.value === (current.relocatedTo ?? '')
        ? {}
        : { relocatedTo: relocatedTo.value }),
      ...(relocatedOn.value === (current.relocatedOn ?? '')
        ? {}
        : { relocatedOn: relocatedOn.value }),
    }
  }

  function save() {
    const current = event.value
    if (!current) return
    return run(async () => {
      // Before the event PUT, so the pin on `features` is in the answer the editor shows.
      if (featuresChanged.value) {
        const order = EVENT_FEATURES.map((feature) => feature.slug as string)
        const slugs = [...features.value].sort((a, b) => order.indexOf(a) - order.indexOf(b))
        showFeatures(await setEventFeatures(current.id, slugs))
      }
      // Checked before any write, so a refused timetable leaves the event as it was.
      const slots = timetableChanged.value ? timetableSlots() : null
      let saved = await updateEvent(
        current.id,
        toEventRequest(current, {
          eventType: eventType.value,
          status: status.value,
          ...relocationEdit(current),
          genre: genre.value,
          subtitle: subtitle.value,
          description: description.value,
          artists: lineupToSave(),
          promoterIds: promoterIds.value,
          // Sent unless the festivals failed to load, so a failed read cannot clear a link.
          ...(festivalsFailed.value ? {} : { festivalId: festivalId.value }),
          ...pickEdit(),
          ...spokenLanguagesEdit(),
          ...extraEventTypesEdit(),
        }),
      )
      // After the event PUT, so an act added in this edit is on the lineup the timetable names.
      if (slots) saved = await setTimetable(current.id, slots)
      show(saved)
      onSaved(saved)
    })
  }

  function unpin(field: string) {
    const current = event.value
    if (!current) return
    return run(async () => {
      await unpinField(current.id, field)
      // The DELETE answers 204, so the pins are read back rather than guessed.
      show(await fetchEvent(current.id))
      if (field === 'features') await loadFeatures(current.id)
    })
  }

  return {
    event,
    eventType,
    status,
    relocatedTo,
    relocatedOn,
    moved,
    genre,
    spokenLanguages,
    extraEventTypes,
    subtitle,
    description,
    lineup,
    times,
    nights,
    stages,
    b2b,
    promoterIds,
    festivalId,
    festivalsFailed,
    pickUntil,
    storedFeatures,
    features,
    featuresError,
    names,
    loading,
    error,
    busy,
    nameOf,
    addPromoter,
    removePromoter,
    save,
    unpin,
  }
}
