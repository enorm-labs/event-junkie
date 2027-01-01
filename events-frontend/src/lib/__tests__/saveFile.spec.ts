import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { shareOrDownloadFile } from '@/lib/saveFile'

const blob = new Blob(['x'], { type: 'image/png' })
const click = vi.fn<() => void>()

function device({ touch, share }: { touch: boolean; share?: (data: ShareData) => Promise<void> }) {
  vi.stubGlobal('matchMedia', () => ({ matches: touch }))
  vi.stubGlobal('navigator', share ? { canShare: () => true, share } : {})
}

beforeEach(() => {
  vi.stubGlobal('URL', { createObjectURL: () => 'blob:x', revokeObjectURL: () => {} })
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(click)
  vi.useFakeTimers()
})
afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  vi.useRealTimers()
  click.mockClear()
})

describe('shareOrDownloadFile', () => {
  it('opens the share sheet with the file on a touch device', async () => {
    const share = vi.fn<(data: ShareData) => Promise<void>>().mockResolvedValue()
    device({ touch: true, share })
    expect(await shareOrDownloadFile(blob, 'night.png')).toBe('shared')
    expect(share.mock.calls[0]![0].files![0]!.name).toBe('night.png')
    expect(click).not.toHaveBeenCalled()
  })

  it('downloads with a mouse, and where the browser shares no files', async () => {
    device({ touch: false, share: () => Promise.resolve() })
    expect(await shareOrDownloadFile(blob, 'night.png')).toBe('downloaded')
    device({ touch: true })
    expect(await shareOrDownloadFile(blob, 'night.png')).toBe('downloaded')
    expect(click).toHaveBeenCalledTimes(2)
  })

  it('downloads when sharing fails, but not when the visitor closes the sheet', async () => {
    device({ touch: true, share: () => Promise.reject(new DOMException('', 'NotAllowedError')) })
    expect(await shareOrDownloadFile(blob, 'night.png')).toBe('downloaded')
    device({ touch: true, share: () => Promise.reject(new DOMException('', 'AbortError')) })
    expect(await shareOrDownloadFile(blob, 'night.png')).toBe('cancelled')
    expect(click).toHaveBeenCalledTimes(1)
  })
})
