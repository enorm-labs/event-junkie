import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

import { describe, expect, it } from 'vitest'

import { LOCALES } from '@/i18n/locales'
import {
  ACCESS_FILTERS,
  inCharacterOrder,
  VENUE_ACCESS,
  VENUE_CHARACTERS,
} from '@/lib/venueCharacters'

const ALL_TAGS = [...VENUE_CHARACTERS, ...VENUE_ACCESS]

/** Every character tag has a label in every language; read from disk for the reason `messages.spec.ts` gives. */
describe('VENUE_CHARACTERS', () => {
  it.each(LOCALES)('has a %s label for every tag', (locale) => {
    const file = resolve(process.cwd(), `src/i18n/messages/${locale}/venueCharacter.json`)
    const labels = JSON.parse(readFileSync(file, 'utf8')) as Record<string, string>

    expect(Object.keys(labels).sort()).toEqual([...ALL_TAGS].sort())
    for (const slug of ALL_TAGS) expect(labels[slug]).toBeTruthy()
  })

  it('lists each tag once, in one group', () => {
    expect(new Set(ALL_TAGS).size).toBe(ALL_TAGS.length)
  })

  it('offers no wheelchair level and no missing feature as an access checkbox', () => {
    expect(VENUE_ACCESS.slice(0, 3)).toEqual([
      'wheelchair-accessible',
      'partly-wheelchair-accessible',
      'not-wheelchair-accessible',
    ])
    expect(ACCESS_FILTERS).toEqual(VENUE_ACCESS.slice(3))
  })
})

describe('inCharacterOrder', () => {
  it('sorts by the display order and puts an unknown slug last', () => {
    const slugs = ['awareness-team', 'sober', 'queer', 'diy-collective']
    expect(inCharacterOrder(slugs, (s) => s)).toEqual([
      'queer',
      'diy-collective',
      'awareness-team',
      'sober',
    ])
  })

  it('leaves its input alone', () => {
    const slugs = ['awareness-team', 'queer']
    inCharacterOrder(slugs, (s) => s)
    expect(slugs).toEqual(['awareness-team', 'queer'])
  })
})
