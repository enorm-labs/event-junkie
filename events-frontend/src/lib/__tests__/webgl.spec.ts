import { afterEach, describe, expect, it, vi } from 'vitest'

vi.unmock('@/lib/webgl')

afterEach(() => {
  vi.restoreAllMocks()
  vi.resetModules()
})

async function probeWith(context: (kind: string) => unknown) {
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockImplementation(
    context as HTMLCanvasElement['getContext'],
  )
  const { webglSupported } = await import('@/lib/webgl')
  return webglSupported
}

describe('webglSupported', () => {
  it('is false when the browser gives no WebGL context', async () => {
    const webglSupported = await probeWith(() => null)

    expect(webglSupported()).toBe(false)
  })

  it('is true with a WebGL 1 context, and gives the probe context back', async () => {
    const loseContext = vi.fn<() => void>()
    const gl = { getExtension: () => ({ loseContext }) }
    const webglSupported = await probeWith((kind) => (kind === 'webgl' ? gl : null))

    expect(webglSupported()).toBe(true)
    expect(loseContext).toHaveBeenCalledOnce()
  })

  it('probes once and keeps the answer', async () => {
    const getContext = vi.fn<(kind: string) => null>(() => null)
    const webglSupported = await probeWith(getContext)

    webglSupported()
    webglSupported()
    expect(getContext).toHaveBeenCalledTimes(2) // webgl2, then webgl, on the first call only
  })
})
