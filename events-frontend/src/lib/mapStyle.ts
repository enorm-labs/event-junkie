/**
 * The parts of the venue map that are functions of the theme, the language and the radius, kept
 * apart from the MapLibre instance so they can be tested without one.
 */
import { layers, namedFlavor } from '@protomaps/basemaps'
import type { GeoJSONSource, StyleSpecification } from 'maplibre-gl'
import { circlePolygon, type Position } from '@/lib/geo'

export const ATTRIBUTION =
  '<a href="https://www.openstreetmap.org/copyright">© OpenStreetMap</a> · <a href="https://protomaps.com">Protomaps</a>'

export function style(dark: boolean, lang: string): StyleSpecification {
  const base = new URL(`${import.meta.env.BASE_URL}map/`, window.location.origin).href
  const flavor = dark ? 'dark' : 'light'
  return {
    version: 8,
    glyphs: `${base}fonts/{fontstack}/{range}.pbf`,
    sprite: `${base}sprites/${flavor}`,
    sources: {
      protomaps: {
        type: 'vector',
        url: `pmtiles://${base}berlin.pmtiles`,
        attribution: ATTRIBUTION,
      },
    },
    layers: layers('protomaps', namedFlavor(flavor), { lang }),
  }
}

export function radiusRing(
  origin: Position | null | undefined,
  radiusKm: number | null | undefined,
): [number, number][] | null {
  return origin && radiusKm ? circlePolygon(origin, radiusKm) : null
}

/**
 * A CSS custom property as `rgb()`. The tokens are `oklch()`, which MapLibre's style colours do not
 * parse; a canvas converts any colour the browser knows.
 */
export function tokenColor(name: string): string {
  const canvas = document.createElement('canvas').getContext('2d')
  const value = getComputedStyle(document.documentElement).getPropertyValue(name).trim()
  if (!canvas || !value) return 'grey'
  canvas.fillStyle = value
  canvas.fillRect(0, 0, 1, 1)
  const [r, g, b] = canvas.getImageData(0, 0, 1, 1).data
  return `rgb(${r}, ${g}, ${b})`
}

export function radiusData(
  origin: Position | null | undefined,
  radiusKm: number | null | undefined,
): Parameters<GeoJSONSource['setData']>[0] {
  const ring = radiusRing(origin, radiusKm)
  return {
    type: 'FeatureCollection',
    features: ring
      ? [{ type: 'Feature', properties: {}, geometry: { type: 'Polygon', coordinates: [ring] } }]
      : [],
  }
}
