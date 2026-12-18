let supported: boolean | undefined

/**
 * Whether this browser can draw a MapLibre map. A view reads it before the first paint, so a browser
 * without WebGL shows the list from the start instead of a map-sized box that then collapses (#6897).
 */
export function webglSupported(): boolean {
  if (supported === undefined) supported = probe()
  return supported
}

function probe(): boolean {
  try {
    const canvas = document.createElement('canvas')
    const gl = canvas.getContext('webgl2') ?? canvas.getContext('webgl')
    // A probe context counts against the browser's limit, so give it back at once.
    gl?.getExtension('WEBGL_lose_context')?.loseContext()
    return gl !== null
  } catch {
    return false
  }
}
