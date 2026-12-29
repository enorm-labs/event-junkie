import { afterEach, describe, expect, it, vi } from 'vitest'

import { circlePolygon } from '@/lib/geo'
import { ATTRIBUTION, radiusData, radiusRing, style, tokenColor } from '@/lib/mapStyle'

const ORIGIN = { latitude: 52.5112, longitude: 13.4432 }

describe('style', () => {
  it('serves the light flavour from this site', () => {
    const spec = style(false, 'en')
    const base = new URL(`${import.meta.env.BASE_URL}map/`, window.location.origin).href
    expect(spec.version).toBe(8)
    expect(spec.sprite).toBe(`${base}sprites/light`)
    expect(spec.glyphs).toBe(`${base}fonts/{fontstack}/{range}.pbf`)
    expect(spec.sources.protomaps).toEqual({
      type: 'vector',
      url: `pmtiles://${base}berlin.pmtiles`,
      attribution: ATTRIBUTION,
    })
    expect(spec.layers.length).toBeGreaterThan(0)
  })

  it('switches the sprite and the layer colours in the dark', () => {
    const light = style(false, 'en')
    const dark = style(true, 'en')
    expect(dark.sprite).toMatch(/sprites\/dark$/)
    expect(dark.layers).not.toEqual(light.layers)
  })

  it('labels the map in the given language', () => {
    expect(JSON.stringify(style(false, 'de').layers)).toContain('name:de')
    expect(JSON.stringify(style(false, 'en').layers)).not.toContain('name:de')
  })
})

describe('radiusRing', () => {
  it('is empty without an origin or a radius', () => {
    expect(radiusRing(null, 2)).toBeNull()
    expect(radiusRing(ORIGIN, null)).toBeNull()
    expect(radiusRing(undefined, undefined)).toBeNull()
  })

  it('is the circle of the radius around the origin', () => {
    expect(radiusRing(ORIGIN, 2)).toEqual(circlePolygon(ORIGIN, 2))
  })
})

describe('radiusData', () => {
  it('has no feature without a ring', () => {
    expect(radiusData(ORIGIN, null)).toEqual({ type: 'FeatureCollection', features: [] })
  })

  it('holds the ring as one polygon', () => {
    expect(radiusData(ORIGIN, 2)).toEqual({
      type: 'FeatureCollection',
      features: [
        {
          type: 'Feature',
          properties: {},
          geometry: { type: 'Polygon', coordinates: [circlePolygon(ORIGIN, 2)] },
        },
      ],
    })
  })
})

describe('tokenColor', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    document.documentElement.style.removeProperty('--primary')
  })

  it('falls back to grey for a token that is not set, or without a canvas', () => {
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null)
    expect(tokenColor('--primary')).toBe('grey')
    document.documentElement.style.setProperty('--primary', 'oklch(0.5 0.1 250)')
    expect(tokenColor('--primary')).toBe('grey')
  })

  it('converts the token through a canvas, read at call time', () => {
    const context = {
      fillStyle: '',
      fillRect: vi.fn<CanvasRenderingContext2D['fillRect']>(),
      getImageData: vi.fn<() => { data: number[] }>(() => ({ data: [12, 34, 56, 255] })),
    }
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(
      context as unknown as CanvasRenderingContext2D,
    )
    document.documentElement.style.setProperty('--primary', 'oklch(0.5 0.1 250)')
    expect(tokenColor('--primary')).toBe('rgb(12, 34, 56)')
    expect(context.fillStyle).toBe('oklch(0.5 0.1 250)')
  })
})
