import { describe, expect, it } from 'vitest'

import { shownEventTypes } from '@/lib/eventTypes'

describe('shownEventTypes', () => {
  it('puts the primary first, then the extras in display order (#6762)', () => {
    expect(shownEventTypes('SHOW', ['READING', 'COMEDY', 'CONCERT'])).toEqual([
      'SHOW',
      'CONCERT',
      'COMEDY',
      'READING',
    ])
  })

  it('never repeats the primary and never shows OTHER', () => {
    expect(shownEventTypes('SHOW', ['SHOW', 'OTHER'])).toEqual(['SHOW'])
    expect(shownEventTypes('OTHER', ['COMEDY'])).toEqual(['COMEDY'])
  })

  it('shows the primary alone when there are no extras, or the field is missing', () => {
    expect(shownEventTypes('PARTY', [])).toEqual(['PARTY'])
    expect(shownEventTypes('PARTY', undefined)).toEqual(['PARTY'])
    expect(shownEventTypes(undefined, undefined)).toEqual([])
  })
})
