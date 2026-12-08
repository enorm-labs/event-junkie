import { afterEach, describe, expect, it, vi } from 'vitest'

import { countOutbound } from '@/lib/outbound'

describe('countOutbound', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('sends one beacon with the event and the link, and nothing else', () => {
    const sendBeacon = vi.fn<(url: string) => boolean>(() => true)
    vi.stubGlobal('navigator', { sendBeacon })

    countOutbound('2026-12-08-lido-tonight & more', 'TICKET')

    expect(sendBeacon).toHaveBeenCalledExactlyOnceWith(
      '/api/events/2026-12-08-lido-tonight%20%26%20more/outbound?link=TICKET',
    )
  })

  it('does nothing in a browser without beacons, and swallows a refusal', () => {
    vi.stubGlobal('navigator', {})
    expect(() => countOutbound('x', 'SOURCE')).not.toThrow()

    vi.stubGlobal('navigator', {
      sendBeacon: () => {
        throw new TypeError('refused')
      },
    })
    expect(() => countOutbound('x', 'SOURCE')).not.toThrow()
  })
})
