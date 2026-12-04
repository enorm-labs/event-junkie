import { describe, expect, it } from 'vitest'

import type { EventDetail } from '@/api/types'
import { descriptionFor } from '@/lib/description'

/**
 * Which text a page shows, and what language it declares for it.
 *
 * The failure this guards is not a blank page: it is a page that shows German prose and tells a
 * screen reader, a crawler and the browser's translate feature that it is English. That was true
 * of every event page before ADR-026, and it is invisible without an assertion.
 */
const event = (fields: Partial<EventDetail> = {}): EventDetail =>
  ({
    slug: '2026-06-12-lido-test-act',
    title: 'Test Act',
    ...fields,
  }) as EventDetail

describe('descriptionFor', () => {
  // Event 12923: a Russian original, translated into English, read under German chrome too.
  it('shows the translation in both locales when the original is in neither language', () => {
    const russian = event({
      description: 'Легендарная группа в твоём городе',
      descriptionLanguage: 'und',
      descriptionAlt: 'The legendary band in your city',
      descriptionAltLanguage: 'en',
      descriptionAltOrigin: 'MACHINE',
    })
    const translation = {
      text: 'The legendary band in your city',
      formatted: 'The legendary band in your city',
      lang: 'en',
      machine: true,
      side: 'alt',
    }

    expect(descriptionFor(russian, 'de')).toEqual(translation)
    expect(descriptionFor(russian, 'en')).toEqual(translation)
  })

  it('keeps an undetermined original, undeclared, until it has a translation', () => {
    const chosen = descriptionFor(
      event({ description: 'Легендарная группа в твоём городе', descriptionLanguage: 'und' }),
      'de',
    )

    expect(chosen).toEqual({
      text: 'Легендарная группа в твоём городе',
      formatted: 'Легендарная группа в твоём городе',
      lang: null,
      machine: false,
      side: 'original',
    })
  })

  // An unclassified original (a line-up, a short note) keeps the old fallback: its own text, not the alt.
  it('keeps an unclassified original over an alt in the other locale', () => {
    const chosen = descriptionFor(
      event({
        description: 'Kurz',
        descriptionLanguage: null,
        descriptionAlt: 'Short',
        descriptionAltLanguage: 'en',
        descriptionAltOrigin: 'PUBLISHER',
      }),
      'de',
    )

    expect(chosen?.side).toBe('original')
  })

  it('shows the original when it is already in the visitor’s language', () => {
    const chosen = descriptionFor(
      event({ description: 'Ein Abend mit Aussicht', descriptionLanguage: 'de' }),
      'de',
    )

    expect(chosen).toEqual({
      text: 'Ein Abend mit Aussicht',
      formatted: 'Ein Abend mit Aussicht',
      lang: 'de',
      machine: false,
      side: 'original',
    })
  })

  it('prefers the other-language text when the visitor reads that language', () => {
    const chosen = descriptionFor(
      event({
        description: 'Ein Abend mit Aussicht',
        descriptionLanguage: 'de',
        descriptionAlt: 'An evening with a view',
        descriptionAltLanguage: 'en',
        descriptionAltOrigin: 'PUBLISHER',
      }),
      'en',
    )

    expect(chosen).toEqual({
      text: 'An evening with a view',
      formatted: 'An evening with a view',
      lang: 'en',
      machine: false,
      side: 'alt',
    })
  })

  // The disclosure the page shows hangs off this flag, and ADR-026 makes it non-optional.
  it('reports a machine translation as one', () => {
    const chosen = descriptionFor(
      event({
        description: 'Ein Abend mit Aussicht',
        descriptionLanguage: 'de',
        descriptionAlt: 'An evening with a view',
        descriptionAltLanguage: 'en',
        descriptionAltOrigin: 'MACHINE',
      }),
      'en',
    )

    expect(chosen).toEqual({
      text: 'An evening with a view',
      formatted: 'An evening with a view',
      lang: 'en',
      machine: true,
      side: 'alt',
    })
  })

  // A description a visitor cannot read still says who is playing. It stays, marked.
  it('falls back to the original in its own language', () => {
    const chosen = descriptionFor(
      event({ description: 'Ein Abend mit Aussicht', descriptionLanguage: 'de' }),
      'en',
    )

    expect(chosen).toEqual({
      text: 'Ein Abend mit Aussicht',
      formatted: 'Ein Abend mit Aussicht',
      lang: 'de',
      machine: false,
      side: 'original',
    })
  })

  // An unclassified text claims nothing rather than claiming the page's locale.
  it('declares no language for an unclassified description', () => {
    const chosen = descriptionFor(event({ description: 'Doors 19:30' }), 'en')

    expect(chosen).toEqual({
      text: 'Doors 19:30',
      formatted: 'Doors 19:30',
      lang: null,
      machine: false,
      side: 'original',
    })
  })

  it('returns null when the event has no description', () => {
    expect(descriptionFor(event(), 'en')).toBeNull()
    expect(descriptionFor(event({ descriptionWithheld: true }), 'de')).toBeNull()
  })

  // A language outside the two the site publishes is data we cannot act on, so it is not a `lang`.
  it('ignores a language it does not publish', () => {
    const chosen = descriptionFor(
      event({ description: 'Un dúo argentino', descriptionLanguage: 'es' }),
      'en',
    )

    expect(chosen).toEqual({
      text: 'Un dúo argentino',
      formatted: 'Un dúo argentino',
      lang: null,
      machine: false,
      side: 'original',
    })
  })
})

describe('descriptionFor, on a venue', () => {
  const venue = {
    description: 'A former cinema on the canal.',
    descriptionLanguage: 'en',
    descriptionAlt: 'Ein früheres Kino am Kanal.',
    descriptionAltLanguage: 'de',
  }

  it('gives the visitor the text in their own language', () => {
    expect(descriptionFor(venue, 'de')).toEqual({
      text: 'Ein früheres Kino am Kanal.',
      formatted: 'Ein früheres Kino am Kanal.',
      lang: 'de',
      machine: false,
      side: 'alt',
    })
  })

  it('never marks a venue text as machine-made, because it carries no origin', () => {
    expect(descriptionFor(venue, 'de')!.machine).toBe(false)
    expect(descriptionFor(venue, 'en')!.machine).toBe(false)
  })

  it('falls back to the English original when there is no German', () => {
    const english = { description: 'Only English here.', descriptionLanguage: 'en' }
    expect(descriptionFor(english, 'de')).toEqual({
      text: 'Only English here.',
      formatted: 'Only English here.',
      lang: 'en',
      machine: false,
      side: 'original',
    })
  })
})

describe('descriptionFor, formatted (#5857)', () => {
  it('gives the formatted text of the side it shows, and the plain text beside it', () => {
    const tresor = event({
      description: 'Aquabahn\n\nElectro.',
      descriptionFormatted: '## Aquabahn\n\nElectro.',
      descriptionLanguage: 'en',
      descriptionAlt: 'Aquabahn\n\nElektro.',
      descriptionAltFormatted: '## Aquabahn\n\nElektro.',
      descriptionAltLanguage: 'de',
      descriptionAltOrigin: 'MACHINE',
    } as Partial<EventDetail>)
    expect(descriptionFor(tresor, 'en')).toMatchObject({
      text: 'Aquabahn\n\nElectro.',
      formatted: '## Aquabahn\n\nElectro.',
    })
    expect(descriptionFor(tresor, 'de')).toMatchObject({
      text: 'Aquabahn\n\nElektro.',
      formatted: '## Aquabahn\n\nElektro.',
    })
  })
})
