/** Whether the OS asks for reduced motion. jsdom has no `matchMedia`; there motion is allowed. */
export function prefersReducedMotion(): boolean {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false
}

/** `smooth`, unless the OS asks for reduced motion. */
export function scrollMotion(): ScrollBehavior {
  return prefersReducedMotion() ? 'auto' : 'smooth'
}
