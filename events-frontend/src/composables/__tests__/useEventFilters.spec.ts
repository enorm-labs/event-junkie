import { beforeEach, describe, expect, it, vi } from 'vitest'
import { reactive } from 'vue'

const route = reactive<{ query: Record<string, string | string[]> }>({ query: {} })
const push = vi.fn<(location: unknown) => void>()

vi.mock('vue-router', () => ({
  useRoute: () => route,
  useRouter: () => ({ push }),
}))

const { useEventFilters } = await import('@/composables/useEventFilters')

describe('useEventFilters', () => {
  beforeEach(() => {
    route.query = {}
    push.mockClear()
  })

  it('reads one event type or a repeated one as a list', () => {
    const { filters, queryList } = useEventFilters()
    expect(filters.value.eventType).toBeUndefined()

    route.query = { eventType: 'PARTY' }
    expect(filters.value.eventType).toEqual(['PARTY'])

    route.query = { eventType: ['CONCERT', '', 'PARTY'] }
    expect(queryList('eventType')).toEqual(['CONCERT', 'PARTY'])
  })

  it('reads one genre family or a repeated one as a list', () => {
    const { filters } = useEventFilters()
    route.query = { family: 'electronic' }
    expect(filters.value.family).toEqual(['electronic'])

    route.query = { family: ['electronic', 'hip-hop'] }
    expect(filters.value.family).toEqual(['electronic', 'hip-hop'])
  })

  it('reads one style or a repeated one as a list (#3980)', () => {
    const { filters } = useEventFilters()
    expect(filters.value.genre).toBeUndefined()

    route.query = { genre: 'techno' }
    expect(filters.value.genre).toEqual(['techno'])

    route.query = { genre: ['techno', '', 'house'] }
    expect(filters.value.genre).toEqual(['techno', 'house'])
  })

  it('sends the language only while the type filter selects only types that carry one', () => {
    const { filters } = useEventFilters()
    route.query = { language: 'en' }
    expect(filters.value.language).toBeUndefined()

    route.query = { eventType: ['COMEDY', 'CONCERT'], language: 'en' }
    expect(filters.value.language).toBeUndefined()

    route.query = { eventType: ['COMEDY', 'READING'], language: ['en', 'de'] }
    expect(filters.value.language).toEqual(['en', 'de'])
  })

  it('reads one event feature or a repeated one as a list, whatever the type filter says', () => {
    const { filters } = useEventFilters()
    expect(filters.value.feature).toBeUndefined()

    route.query = { feature: 'queer' }
    expect(filters.value.feature).toEqual(['queer'])

    route.query = { eventType: 'CONCERT', feature: ['queer', '', 'open-end'] }
    expect(filters.value.feature).toEqual(['queer', 'open-end'])
  })

  it('reads the access tags as a list, and keeps only a wheelchair level it knows', () => {
    const { filters } = useEventFilters()
    expect(filters.value.wheelchair).toBeUndefined()
    expect(filters.value.access).toBeUndefined()

    route.query = { wheelchair: 'partial', access: 'lift' }
    expect(filters.value.wheelchair).toBe('partial')
    expect(filters.value.access).toEqual(['lift'])

    route.query = { wheelchair: 'steps', access: ['lift', '', 'hearing-loop'] }
    expect(filters.value.wheelchair).toBeUndefined()
    expect(filters.value.access).toEqual(['lift', 'hearing-loop'])
  })

  it('reads the room sizes as a list', () => {
    const { filters } = useEventFilters()
    expect(filters.value.sizeClass).toBeUndefined()

    route.query = { sizeClass: 'small' }
    expect(filters.value.sizeClass).toEqual(['small'])

    route.query = { sizeClass: ['small', '', 'large'] }
    expect(filters.value.sizeClass).toEqual(['small', 'large'])
  })

  it('reads one venue type or a repeated one as a list', () => {
    const { filters } = useEventFilters()
    expect(filters.value.venueType).toBeUndefined()

    route.query = { venueType: 'club' }
    expect(filters.value.venueType).toEqual(['club'])

    route.query = { venueType: ['club', '', 'bar'] }
    expect(filters.value.venueType).toEqual(['club', 'bar'])
  })

  it('reads an old one-venue link or a repeated venue as a list', () => {
    const { filters } = useEventFilters()
    expect(filters.value.venue).toBeUndefined()

    route.query = { venue: 'lido' }
    expect(filters.value.venue).toEqual(['lido'])

    route.query = { venue: ['lido', '', 'astra'] }
    expect(filters.value.venue).toEqual(['lido', 'astra'])
  })

  it('drops an empty list from the URL and resets the page', () => {
    route.query = { eventType: ['CONCERT', 'PARTY'], page: '3', venue: 'lido' }
    useEventFilters().applyFilters({ eventType: [] })
    expect(push).toHaveBeenCalledWith({ query: { venue: 'lido' } })
  })
})
