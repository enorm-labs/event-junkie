/** The room sizes a venue falls into, as the BFF's `SizeClass` names them (#7785): small up to 250, large from 1000. */
export const SIZE_CLASSES = ['small', 'medium', 'large'] as const

export type SizeClass = (typeof SIZE_CLASSES)[number]

/** The i18n key of a size's label, under `events.filters`. */
export function sizeClassKey(size: string): string {
  return `events.filters.sizeClass.${size}`
}

export function isSizeClass(value: string): value is SizeClass {
  return (SIZE_CLASSES as readonly string[]).includes(value)
}
