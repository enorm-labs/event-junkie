import type { VenueCharacter } from '@/api/types'

// The venue tags in display order, each in its group. A Record so the compiler rejects a missing or unknown slug against
// the generated union, which comes from `VenueCharacterTag` in events-core. Labels live in i18n under
// `venueCharacter.<slug>`; an unknown slug renders as itself.

type Group = 'character' | 'wheelchair' | 'access'

const DISPLAY_ORDER: Record<VenueCharacter, Group> = {
  queer: 'character',
  'sex-positive': 'character',
  'diy-collective': 'character',
  'awareness-team': 'character',
  'safer-space-policy': 'character',
  'quiet-room': 'character',
  'all-gender-toilets': 'character',
  'free-water': 'character',
  'smoke-free': 'character',
  'dress-code': 'character',
  'fetish-dress-code': 'character',
  'no-photo-policy': 'character',
  'cash-only': 'character',
  'wheelchair-accessible': 'wheelchair',
  'partly-wheelchair-accessible': 'wheelchair',
  'not-wheelchair-accessible': 'wheelchair',
  lift: 'access',
  'accessible-toilet': 'access',
  'wheelchair-spaces': 'access',
  'disabled-parking': 'access',
  'hearing-loop': 'access',
  'assistance-dogs': 'access',
  'free-companion': 'access',
}

const ALL: readonly string[] = Object.keys(DISPLAY_ORDER)
const inGroup = (...groups: Group[]) =>
  ALL.filter((slug) => groups.includes(DISPLAY_ORDER[slug as VenueCharacter]))

/** What the venue says about its space and its door: the "Features" filter and the venue page's character row. */
export const VENUE_CHARACTERS: readonly string[] = inGroup('character')

/** The access tags, wheelchair level first: the venue page's access row (#7094). */
export const VENUE_ACCESS: readonly string[] = inGroup('wheelchair', 'access')

/** The access tags the "Access" filter offers as checkboxes. The wheelchair level is its own choice of one. */
export const ACCESS_FILTERS: readonly string[] = inGroup('access')

/** The BFF orders tags by slug; this puts them in display order, an unknown slug last. */
export function inCharacterOrder<T>(items: readonly T[], slug: (item: T) => string): T[] {
  const rank = (item: T) => {
    const index = ALL.indexOf(slug(item))
    return index < 0 ? ALL.length : index
  }
  return [...items].sort((a, b) => rank(a) - rank(b))
}
