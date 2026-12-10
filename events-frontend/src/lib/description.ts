import type { Locale } from '@/i18n/locales'

/**
 * Which description to show, and what language to declare for it. A German text under English
 * chrome is what the venue published; claiming it is English is the defect. So the page shows the
 * visitor's locale where a text exists in it and marks the language either way (ADR-026). One
 * function shared by the view, the page meta, the structured data and, through those, the
 * injector; `injector/__tests__/parity.spec.ts` asserts the two heads agree.
 */
export interface ChosenDescription {
  /** The text as plain text: the page meta, the structured data and anything else that is not the page body. */
  text: string
  /**
   * The same text with the venue's headings and emphasis (#5857), for the page body only. Equals
   * [text] when the API sends no formatted field.
   */
  formatted: string
  /** BCP 47 language for `lang` and `inLanguage`, or null when the language is unknown. */
  lang: Locale | null
  /** True when a machine produced this text, which the page must disclose. */
  machine: boolean
  /** Which field the text is: `description` or `descriptionAlt`. A credit belongs to the one shown. */
  side: 'original' | 'alt'
}

/**
 * Anything that carries a description in up to two languages: an event, a venue, a promoter and an
 * artist, one rule, so this is structural. `descriptionAltOrigin` is optional because only event text and
 * an artist's Wikipedia lead can be machine-made (#1861); a venue or promoter description is our own prose
 * in both languages (#1210, #328).
 */
export interface Described {
  description?: string | null
  descriptionLanguage?: string | null
  descriptionAlt?: string | null
  descriptionAltLanguage?: string | null
  descriptionAltOrigin?: string | null
  /** The description with the Markdown subset of `lib/formattedDescription.ts`; only an event carries it. */
  descriptionFormatted?: string | null
  descriptionAltFormatted?: string | null
}

const isLocale = (value: string | null | undefined): value is Locale =>
  value === 'de' || value === 'en'

/** BCP 47 "undetermined": the importer's mark for an original in neither locale's language (#4665). */
const UNDETERMINED = 'und'

/**
 * The description for [locale], or null. The locale's own text wins. An original in neither locale's
 * language gives way to its translation in both. Failing that the original in its own language,
 * which still says who is playing.
 */
export function descriptionFor(subject: Described, locale: Locale): ChosenDescription | null {
  const original = subject.description
  const originalLang = isLocale(subject.descriptionLanguage) ? subject.descriptionLanguage : null

  const alt = subject.descriptionAlt
  const altLang = isLocale(subject.descriptionAltLanguage) ? subject.descriptionAltLanguage : null
  const altIsMachine = subject.descriptionAltOrigin === 'MACHINE'
  const originalFormatted = subject.descriptionFormatted || original || ''
  const altFormatted = subject.descriptionAltFormatted || alt || ''

  if (original && originalLang === locale)
    return {
      text: original,
      formatted: originalFormatted,
      lang: locale,
      machine: false,
      side: 'original',
    }
  if (alt && altLang === locale)
    return { text: alt, formatted: altFormatted, lang: locale, machine: altIsMachine, side: 'alt' }
  if (alt && altLang && subject.descriptionLanguage === UNDETERMINED)
    return { text: alt, formatted: altFormatted, lang: altLang, machine: altIsMachine, side: 'alt' }
  if (original)
    return {
      text: original,
      formatted: originalFormatted,
      lang: originalLang,
      machine: false,
      side: 'original',
    }
  return null
}
