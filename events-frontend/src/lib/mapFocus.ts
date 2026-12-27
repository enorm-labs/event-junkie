import type { LngLatLike } from 'maplibre-gl'
import { prefersReducedMotion } from '@/lib/motion'

/** The part of a MapLibre map `revealOnFocus` uses, so a test needs no WebGL. */
export interface FocusableMap {
  getBounds(): { contains(lngLat: LngLatLike): boolean }
  easeTo(options: { center: LngLatLike }): unknown
  jumpTo(options: { center: LngLatLike }): unknown
}

/**
 * Centres the map on a focused marker that lies outside the visible frame.
 * MapLibre keeps an off-frame marker in the tab order, so its focus ring would land off-screen (#7488).
 */
export function revealOnFocus(map: FocusableMap, lngLat: LngLatLike): void {
  if (map.getBounds().contains(lngLat)) return
  if (prefersReducedMotion()) map.jumpTo({ center: lngLat })
  else map.easeTo({ center: lngLat })
}
