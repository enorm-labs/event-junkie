<script setup lang="ts">
import { type AdminEvent, EVENT_STATUSES, EVENT_TYPES, SPOKEN_LANGUAGES } from '@/api/events'
import ClassificationCheck from '@/components/ClassificationCheck.vue'
import FeaturesFieldset from '@/components/FeaturesFieldset.vue'
import FestivalPicker from '@/components/FestivalPicker.vue'
import LineupEditor from '@/components/LineupEditor.vue'
import NamePicker from '@/components/NamePicker.vue'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Textarea } from '@/components/ui/textarea'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { useEventForm } from '@/composables/useEventForm'

const props = defineProps<{ eventId: number | null }>()
const emit = defineEmits<{ close: []; saved: [event: AdminEvent] }>()

const {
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
} = useEventForm(
  () => props.eventId,
  (saved) => emit('saved', saved),
)

const languageNames = new Intl.DisplayNames(['en'], { type: 'language' })
</script>

<template>
  <Sheet :open="eventId !== null" @update:open="(open) => open || emit('close')">
    <SheetContent class="w-full overflow-y-auto sm:max-w-md">
      <SheetHeader>
        <SheetTitle>{{ event?.title ?? 'Event' }}</SheetTitle>
        <SheetDescription>
          <template v-if="event">{{ event.eventDate }} · {{ event.sourceId }}</template>
          <template v-else>Event {{ eventId }}</template>
        </SheetDescription>
      </SheetHeader>

      <div class="flex flex-col gap-4 px-4">
        <p v-if="loading" class="text-muted-foreground">Loading the event…</p>
        <p v-if="error" class="text-destructive" role="alert">{{ error }}</p>

        <form v-if="event" class="flex flex-col gap-4" @submit.prevent="save">
          <label class="flex flex-col gap-1.5" for="edit-subtitle">
            <span class="text-sm font-medium">Subtitle</span>
            <Input
              id="edit-subtitle"
              v-model="subtitle"
              maxlength="500"
              name="subtitle"
              placeholder="No subtitle"
            />
          </label>
          <label class="flex flex-col gap-1.5" for="edit-description">
            <span class="text-sm font-medium">Description</span>
            <Textarea
              id="edit-description"
              v-model="description"
              aria-describedby="edit-description-hint"
              class="max-h-80"
              maxlength="10000"
              name="description"
              placeholder="No description"
              rows="4"
            />
            <span id="edit-description-hint" class="text-xs text-muted-foreground">
              Write it in your own words. Do not paste the venue's text: its licence can forbid that
              or ask for a credit.
            </span>
          </label>
          <label class="flex flex-col gap-1.5" for="edit-event-type">
            <span class="text-sm font-medium">Event type</span>
            <select
              v-model="eventType"
              class="h-8 rounded-lg border border-input bg-transparent px-2.5 text-sm focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
              id="edit-event-type"
              name="eventType"
            >
              <option v-for="type in EVENT_TYPES" :key="type" :value="type">{{ type }}</option>
            </select>
          </label>
          <fieldset class="flex flex-col gap-2" aria-describedby="edit-extra-event-types-hint">
            <legend class="mb-2 text-sm font-medium">Also of type</legend>
            <ul class="grid grid-cols-2 gap-1.5">
              <li v-for="type in EVENT_TYPES.filter((t) => t !== eventType)" :key="type">
                <label :for="`edit-extra-type-${type}`" class="flex items-center gap-2 text-sm">
                  <input
                    :id="`edit-extra-type-${type}`"
                    v-model="extraEventTypes"
                    :value="type"
                    class="size-4"
                    name="extraEventTypes"
                    type="checkbox"
                  />
                  {{ type }}
                </label>
              </li>
            </ul>
            <span id="edit-extra-event-types-hint" class="text-xs text-muted-foreground">
              The event type filter finds the event under each of these too. The site shows the
              event type alone. A changed set is pinned.
            </span>
          </fieldset>
          <label class="flex flex-col gap-1.5" for="edit-status">
            <span class="text-sm font-medium">Status</span>
            <select
              v-model="status"
              aria-describedby="edit-status-hint"
              class="h-8 rounded-lg border border-input bg-transparent px-2.5 text-sm focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
              id="edit-status"
              name="status"
            >
              <option v-for="option in EVENT_STATUSES" :key="option" :value="option">
                {{ option }}
              </option>
            </select>
            <span id="edit-status-hint" class="text-xs text-muted-foreground">
              A changed status is pinned: no import changes it until you unpin it. Any status but
              RELOCATED or POSTPONED clears where the show went.
            </span>
          </label>
          <template v-if="moved">
            <label class="flex flex-col gap-1.5" for="edit-relocated-to">
              <span class="text-sm font-medium">Moved to</span>
              <Input
                id="edit-relocated-to"
                v-model="relocatedTo"
                name="relocatedTo"
                placeholder="The venue the show moved to"
              />
            </label>
            <label class="flex flex-col gap-1.5" for="edit-relocated-on">
              <span class="text-sm font-medium">New date</span>
              <Input id="edit-relocated-on" v-model="relocatedOn" name="relocatedOn" type="date" />
            </label>
          </template>
          <label class="flex flex-col gap-1.5" for="edit-genre">
            <span class="text-sm font-medium">Genre</span>
            <Input id="edit-genre" v-model="genre" name="genre" placeholder="No genre" />
            <span class="text-xs text-muted-foreground">
              Tags now: {{ event.genreTags.length ? event.genreTags.join(', ') : 'none' }}
            </span>
          </label>

          <fieldset class="flex flex-col gap-2" aria-describedby="edit-spoken-languages-hint">
            <legend class="mb-2 text-sm font-medium">Spoken languages</legend>
            <ul class="grid grid-cols-2 gap-1.5">
              <li v-for="code in SPOKEN_LANGUAGES" :key="code">
                <label :for="`edit-spoken-${code}`" class="flex items-center gap-2 text-sm">
                  <input
                    :id="`edit-spoken-${code}`"
                    v-model="spokenLanguages"
                    :value="code"
                    class="size-4"
                    name="spokenLanguages"
                    type="checkbox"
                  />
                  {{ languageNames.of(code) ?? code }}
                </label>
              </li>
            </ul>
            <span id="edit-spoken-languages-hint" class="text-xs text-muted-foreground">
              What is said on stage or on screen. A changed set is pinned: no import changes it
              until you unpin it.
            </span>
          </fieldset>

          <FestivalPicker
            v-model="festivalId"
            v-model:failed="festivalsFailed"
            :event-date="event.eventDate"
            :stored-id="event.festivalId"
          />

          <div class="flex flex-col gap-1.5">
            <div class="flex items-end gap-2">
              <label class="flex min-w-0 flex-1 flex-col gap-1.5" for="edit-pick-until">
                <span class="text-sm font-medium">Our pick until</span>
                <Input
                  id="edit-pick-until"
                  v-model="pickUntil"
                  aria-describedby="edit-pick-until-hint"
                  name="featuredUntil"
                  type="datetime-local"
                />
              </label>
              <Button
                :disabled="pickUntil === ''"
                aria-label="Clear the pick"
                size="sm"
                type="button"
                variant="outline"
                @click="pickUntil = ''"
              >
                Clear
              </Button>
            </div>
            <span id="edit-pick-until-hint" class="text-xs text-muted-foreground">
              Berlin time. Until then the event leads the first page of the site's events list as
              "Our pick". Empty: not picked.
            </span>
          </div>

          <FeaturesFieldset v-model="features" :error="featuresError" :stored="storedFeatures" />

          <LineupEditor
            v-model:b2b="b2b"
            v-model:lineup="lineup"
            v-model:stages="stages"
            v-model:times="times"
            :event-type="eventType"
            :name-of="(id) => nameOf('artists', id)"
            :nights="nights"
            @pick="(row) => names.artists.set(row.id, row)"
          />

          <section class="flex flex-col gap-2" aria-labelledby="promoters-heading">
            <h3 id="promoters-heading" class="text-sm font-medium">Promoters</h3>
            <ul v-if="promoterIds.length" class="flex flex-col gap-1.5">
              <li
                v-for="id in promoterIds"
                :key="id"
                class="flex items-center gap-2"
                data-testid="promoter-row"
              >
                <span class="min-w-0 flex-1 truncate text-sm" :title="nameOf('promoters', id)">
                  {{ nameOf('promoters', id) }}
                </span>
                <Button
                  :aria-label="`Remove ${nameOf('promoters', id)}`"
                  size="xs"
                  type="button"
                  variant="outline"
                  @click="removePromoter(id)"
                >
                  Remove
                </Button>
              </li>
            </ul>
            <p v-else class="text-sm text-muted-foreground">No promoters.</p>
            <NamePicker
              id="add-promoter"
              :exclude="promoterIds"
              kind="promoters"
              label="Add a promoter"
              @pick="addPromoter"
            />
          </section>

          <section class="flex flex-col gap-2" aria-labelledby="pins-heading">
            <h3 id="pins-heading" class="text-sm font-medium">Pinned fields</h3>
            <p class="text-xs text-muted-foreground">
              A saved change pins its field, and the importer keeps the value until it is unpinned.
            </p>
            <ul v-if="event.pinnedFields.length" class="flex flex-col gap-1">
              <li
                v-for="field in event.pinnedFields"
                :key="field"
                class="flex items-center justify-between gap-2"
              >
                <Badge class="font-mono" variant="secondary">{{ field }}</Badge>
                <Button
                  :aria-label="`Unpin ${field}`"
                  :disabled="busy"
                  size="xs"
                  type="button"
                  variant="outline"
                  @click="unpin(field)"
                >
                  Unpin
                </Button>
              </li>
            </ul>
            <p v-else class="text-sm text-muted-foreground">None.</p>
          </section>

          <ClassificationCheck :key="event.id" :event-id="event.id" @leave="emit('close')" />

          <SheetFooter class="px-0">
            <Button :disabled="busy" type="submit">Save</Button>
          </SheetFooter>
        </form>
      </div>
    </SheetContent>
  </Sheet>
</template>
