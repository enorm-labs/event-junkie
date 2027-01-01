/**
 * Handing a file made in the browser to the visitor: the share sheet on a phone, a download elsewhere.
 * Nothing is uploaded, and nothing is stored beyond the file the visitor keeps.
 */

/** Downloads `blob`. Its URL is revoked later rather than at once: Safari reads it after the click. */
export function downloadFile(blob: Blob, name: string): void {
  const href = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = href
  anchor.download = name
  document.body.append(anchor)
  anchor.click()
  anchor.remove()
  setTimeout(() => URL.revokeObjectURL(href), 40_000)
}

/**
 * Opens the share sheet with the file on a touch device, whose sheet can save a picture or send it on, and downloads it
 * otherwise. A desktop sheet often has no way to save, so a mouse gets the download. Closing the sheet downloads nothing.
 */
export async function shareOrDownloadFile(
  blob: Blob,
  name: string,
): Promise<'shared' | 'downloaded' | 'cancelled'> {
  const files = [new File([blob], name, { type: blob.type })]
  if (matchMedia('(pointer: coarse)').matches && navigator.canShare?.({ files })) {
    try {
      await navigator.share({ files })
      return 'shared'
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') return 'cancelled'
    }
  }
  downloadFile(blob, name)
  return 'downloaded'
}
