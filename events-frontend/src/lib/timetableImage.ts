import type { RunningOrderFloor, RunningOrderSet } from '@/lib/runningOrder'
import { timetableGrid } from '@/lib/timetableGrid'

/** What the image says, already in the visitor's language. */
export interface TimetableImageText {
  title: string
  /** The date and the venue. */
  subtitle: string
  /** The site's host, and the day the image was made: a set time can change after it. */
  site: string
  asOf: string
  /** The credit for the line-up's source, which the page shows too (ADR-036). */
  credit: string | null
  weekday: (day: string) => string
  floor: (stage: string | null) => string
  /** The acts of a set as one line: `Kidcat b2b Broccoli`. */
  acts: (set: RunningOrderSet) => string
}

type Ink = 'foreground' | 'muted-foreground'
type Face = 'title' | 'body' | 'name' | 'meta'

export interface ImageLayout {
  width: number
  height: number
  texts: { text: string; x: number; y: number; face: Face; ink: Ink; right?: boolean }[]
  /** One line across all floors where a calendar day begins. */
  lines: { x1: number; x2: number; y: number }[]
  logo: { x: number; y: number; size: number }
}

/** The width of `text` in `face`, in pixels. */
export type Measure = (text: string, face: Face) => number

const FACES: Record<Face, { weight: number; size: number; leading: number }> = {
  title: { weight: 700, size: 30, leading: 36 },
  body: { weight: 400, size: 16, leading: 24 },
  name: { weight: 600, size: 17, leading: 22 },
  meta: { weight: 400, size: 13, leading: 18 },
}
const FONT = '"Geist Variable", sans-serif'
const MARGIN = 40
const COLUMN = 210
const COLUMN_GAP = 16
const DAY_COLUMN = 48
const MIN_WIDTH = 640
const LOGO = 40
/** The image is drawn at twice its layout size, so it stays sharp when a phone zooms in. */
const SCALE = 2

/** The font shorthand of a face, for the canvas and for `document.fonts`. */
function font(face: Face): string {
  return `${FACES[face].weight} ${FACES[face].size}px ${FONT}`
}

/** `text` broken at its spaces to fit `width`; a single word that is wider stays whole. */
function wrap(text: string, face: Face, width: number, measure: Measure): string[] {
  const lines: string[] = []
  for (const word of text.split(' ')) {
    const last = lines[lines.length - 1]
    if (last !== undefined && measure(`${last} ${word}`, face) <= width)
      lines[lines.length - 1] = `${last} ${word}`
    else lines.push(word)
  }
  return lines
}

/**
 * Where everything in the timetable image goes (#7953). It has the floors as columns on the time axis of the page's grid,
 * and every set of every floor, whatever the page has folded.
 */
export function layoutTimetableImage(
  floors: readonly RunningOrderFloor[],
  text: TimetableImageText,
  measure: Measure,
): ImageLayout {
  const grid = timetableGrid(floors)
  const texts: ImageLayout['texts'] = []
  const lines: ImageLayout['lines'] = []
  const left = MARGIN + (grid.days.length ? DAY_COLUMN : 0)
  const width = Math.max(
    MIN_WIDTH,
    left + floors.length * COLUMN + (floors.length - 1) * COLUMN_GAP + MARGIN,
  )
  const right = width - MARGIN
  const columnWidth = (right - left - (floors.length - 1) * COLUMN_GAP) / floors.length
  const columnX = (index: number) => left + index * (columnWidth + COLUMN_GAP)

  /** Writes wrapped text with its top at `y`, and returns the `y` below it. */
  const write = (value: string, x: number, y: number, face: Face, ink: Ink, max: number) => {
    for (const line of wrap(value, face, max, measure)) {
      texts.push({ text: line, x, y, face, ink })
      y += FACES[face].leading
    }
    return y
  }

  let y = write(text.title, MARGIN, MARGIN, 'title', 'foreground', right - MARGIN)
  y = write(text.subtitle, MARGIN, y + 4, 'body', 'muted-foreground', right - MARGIN) + 24
  y = Math.max(
    ...grid.floors.map(({ stage }, index) =>
      write(text.floor(stage), columnX(index), y, 'body', 'muted-foreground', columnWidth),
    ),
  )

  const setHeight = (set: RunningOrderSet) =>
    wrap(text.acts(set), 'name', columnWidth, measure).length * FACES.name.leading +
    (set.start ? FACES.meta.leading : 0) +
    16
  // Each line of the axis goes as far up as the rows, the sets and the day labels above it allow.
  const axis = [y + 8]
  grid.rows.forEach((minutes, index) => {
    const line = index + 1
    axis[line] = Math.max(
      axis[index]! + Math.max(8, minutes / 4),
      ...grid.days.filter((day) => day.line === index).map(() => axis[index]! + 28),
      ...grid.floors.flatMap(({ cells }) =>
        cells.filter(({ to }) => to === line).map(({ set, from }) => axis[from]! + setHeight(set)),
      ),
    )
  })

  for (const { day, line } of grid.days) {
    lines.push({ x1: MARGIN, x2: right, y: axis[line]! })
    write(text.weekday(day), MARGIN, axis[line]! + 8, 'meta', 'foreground', DAY_COLUMN)
  }

  const writeSet = (set: RunningOrderSet, x: number, top: number) => {
    const time = set.start && `${set.start}${set.end ? `–${set.end}` : ''}`
    const below = time ? write(time, x, top + 8, 'meta', 'muted-foreground', columnWidth) : top + 8
    write(text.acts(set), x, below, 'name', 'foreground', columnWidth)
  }
  const bottom = axis[axis.length - 1]!
  y = Math.max(
    ...grid.floors.map(({ cells, untimed }, index) => {
      for (const { set, from } of cells) writeSet(set, columnX(index), axis[from]!)
      return untimed.reduce((top, set) => {
        writeSet(set, columnX(index), top)
        return top + setHeight(set)
      }, bottom)
    }),
  )

  y += 24
  const logo = { x: MARGIN, y, size: LOGO }
  texts.push({
    text: text.site,
    x: MARGIN + LOGO + 12,
    y: y + 9,
    face: 'name',
    ink: 'foreground',
  })
  const notes = [text.credit, text.asOf].filter((note) => note !== null)
  notes.forEach((note, index) =>
    texts.push({
      text: note,
      x: right,
      y: y + (LOGO - notes.length * FACES.meta.leading) / 2 + index * FACES.meta.leading,
      face: 'meta',
      ink: 'muted-foreground',
      right: true,
    }),
  )
  return { width, height: Math.ceil(y + LOGO + MARGIN), texts, lines, logo }
}

/** The dark theme's tokens, whatever theme the page is in: the logo and the poster look are made for it. */
function darkTokens(): (token: string) => string {
  const probe = document.createElement('div')
  probe.className = 'dark'
  probe.hidden = true
  document.body.append(probe)
  const style = getComputedStyle(probe)
  const read = new Map(
    ['background', 'foreground', 'muted-foreground', 'border'].map((token) => [
      token,
      style.getPropertyValue(`--${token}`).trim(),
    ]),
  )
  probe.remove()
  return (token) => read.get(token)!
}

/** Draws the timetable as a PNG in the browser. Only the site's own font and logo are loaded, and nothing is sent. */
export async function renderTimetableImage(
  floors: readonly RunningOrderFloor[],
  text: TimetableImageText,
): Promise<Blob> {
  const canvas = document.createElement('canvas')
  const context = canvas.getContext('2d')
  if (!context) throw new Error('No 2d canvas')
  const logo = new Image()
  logo.src = '/icon-192.png'
  await Promise.all([
    logo.decode(),
    ...(Object.keys(FACES) as Face[]).map((face) => document.fonts.load(font(face))),
  ])

  const layout = layoutTimetableImage(floors, text, (value, face) => {
    context.font = font(face)
    return context.measureText(value).width
  })
  // Resizing a canvas resets its context, so the drawing state is set after it.
  canvas.width = layout.width * SCALE
  canvas.height = layout.height * SCALE
  context.scale(SCALE, SCALE)
  const ink = darkTokens()
  context.fillStyle = ink('background')
  context.fillRect(0, 0, layout.width, layout.height)
  context.fillStyle = ink('border')
  for (const { x1, x2, y } of layout.lines) context.fillRect(x1, y, x2 - x1, 1)
  context.textBaseline = 'middle'
  for (const { text: value, x, y, face, ink: color, right } of layout.texts) {
    context.font = font(face)
    context.fillStyle = ink(color)
    context.textAlign = right ? 'right' : 'left'
    context.fillText(value, x, y + FACES[face].leading / 2)
  }
  context.drawImage(logo, layout.logo.x, layout.logo.y, layout.logo.size, layout.logo.size)

  return new Promise((resolve, reject) =>
    canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error('No image'))), 'image/png'),
  )
}
