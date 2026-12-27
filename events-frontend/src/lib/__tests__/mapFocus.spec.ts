import { afterEach, describe, expect, it, vi } from 'vitest'
import { type FocusableMap, revealOnFocus } from '@/lib/mapFocus'

const MARKER: [number, number] = [13.4, 52.5]

function stubMap(inside: boolean) {
  const map = {
    getBounds: () => ({ contains: () => inside }),
    easeTo: vi.fn<FocusableMap['easeTo']>(),
    jumpTo: vi.fn<FocusableMap['jumpTo']>(),
  }
  return map satisfies FocusableMap
}

function stubReducedMotion(reduce: boolean) {
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: reduce && query === '(prefers-reduced-motion: reduce)',
  }))
}

describe('revealOnFocus', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('leaves the map alone when the marker is inside the frame', () => {
    const map = stubMap(true)
    revealOnFocus(map, MARKER)
    expect(map.easeTo).not.toHaveBeenCalled()
    expect(map.jumpTo).not.toHaveBeenCalled()
  })

  it('eases to a marker outside the frame', () => {
    stubReducedMotion(false)
    const map = stubMap(false)
    revealOnFocus(map, MARKER)
    expect(map.easeTo).toHaveBeenCalledWith({ center: MARKER })
    expect(map.jumpTo).not.toHaveBeenCalled()
  })

  it('jumps to a marker outside the frame when the OS asks for reduced motion', () => {
    stubReducedMotion(true)
    const map = stubMap(false)
    revealOnFocus(map, MARKER)
    expect(map.jumpTo).toHaveBeenCalledWith({ center: MARKER })
    expect(map.easeTo).not.toHaveBeenCalled()
  })
})
