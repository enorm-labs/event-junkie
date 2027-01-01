import { encode } from 'uqr'

import { setKey, type RunningOrderFloor, type RunningOrderSet } from '@/lib/runningOrder'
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
  /** The event page, for the QR code. */
  url: string
  weekday: (day: string) => string
  floor: (stage: string | null) => string
  /** The acts of a set as one line: `Kidcat b2b Broccoli`. */
  acts: (set: RunningOrderSet) => string
}

type Ink = 'foreground' | 'muted-foreground' | 'background'
type Face = 'title' | 'body' | 'name' | 'meta'

export interface ImageLayout {
  width: number
  height: number
  texts: { text: string; x: number; y: number; face: Face; ink: Ink }[]
  /** One line across all floors where a calendar day begins. */
  lines: { x1: number; x2: number; y: number }[]
  /** The light block behind each picked set. A bookmark sits in its top right corner. */
  blocks: { x: number; y: number; width: number; height: number }[]
  logo: { x: number; y: number; size: number }
  /** The QR code with its quiet zone: `size` is the side of the white ground, and `modules` holds `true` for dark. */
  code: { x: number; y: number; size: number; modules: boolean[][] }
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
/** How far a block reaches beyond the column on each side. Two blocks side by side stay 4 pixels apart. */
const BLOCK_PAD = 6
const BOOKMARK = 18
/** Lucide's `bookmark`, on its 24 pixel grid. */
const BOOKMARK_PATH =
  'M17 3a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z'
const MARGIN = 40
const COLUMN = 210
const COLUMN_GAP = 16
const DAY_COLUMN = 48
const MIN_WIDTH = 640
const LOGO = 40
/** The side of one QR module: whole, so its edges stay sharp, and large enough to read after a chat app shrinks the image. */
const MODULE = 3
/** The quiet zone that a reader needs around the code, in modules. */
const QUIET_ZONE = 4
/** The image is drawn at twice its layout size, so it stays sharp when a phone zooms in. */
const SCALE = 2

/** The font shorthand of a face, for the canvas and for `document.fonts`. */
function font(face: Face): string {
  return `${FACES[face].weight} ${FACES[face].size}px ${FONT}`
}

/** `text` broken at its spaces to fit `width`, and inside a word that is wider than a line. */
function wrap(text: string, face: Face, width: number, measure: Measure): string[] {
  const lines: string[] = []
  for (const word of text.split(' ')) {
    const last = lines[lines.length - 1]
    if (last !== undefined && measure(`${last} ${word}`, face) <= width) {
      lines[lines.length - 1] = `${last} ${word}`
      continue
    }
    let line = ''
    for (const letter of word) {
      if (line && measure(line + letter, face) > width) {
        lines.push(line)
        line = ''
      }
      line += letter
    }
    lines.push(line)
  }
  return lines
}

/**
 * Where everything in the timetable image goes (#7953). It has the floors as columns on the time axis of the page's grid,
 * and every set of every floor, whatever the page has folded. With `picks`, the keys of the visitor's sets, those stand
 * on a light block and the others are muted. The block is not violet, because on the page violet marks the set that plays now.
 */
export function layoutTimetableImage(
  floors: readonly RunningOrderFloor[],
  text: TimetableImageText,
  measure: Measure,
  picks: ReadonlySet<string> | null = null,
): ImageLayout {
  const grid = timetableGrid(floors)
  const texts: ImageLayout['texts'] = []
  const lines: ImageLayout['lines'] = []
  const blocks: ImageLayout['blocks'] = []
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

  const isPicked = (set: RunningOrderSet) => picks?.has(setKey(set)) ?? false
  /** A picked set without a time has its name on the bookmark's line, and leaves room for it. */
  const nameWidth = (set: RunningOrderSet) =>
    isPicked(set) && !set.start ? columnWidth - BOOKMARK : columnWidth
  const setHeight = (set: RunningOrderSet) =>
    wrap(text.acts(set), 'name', nameWidth(set), measure).length * FACES.name.leading +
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
    const picked = isPicked(set)
    if (picked)
      blocks.push({
        x: x - BLOCK_PAD,
        y: top + 2,
        width: columnWidth + 2 * BLOCK_PAD,
        height: setHeight(set) - 4,
      })
    const timeInk = picked ? 'background' : 'muted-foreground'
    const below = time ? write(time, x, top + 8, 'meta', timeInk, columnWidth) : top + 8
    const nameInk = picked ? 'background' : picks ? 'muted-foreground' : 'foreground'
    write(text.acts(set), x, below, 'name', nameInk, nameWidth(set))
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

  y = Math.ceil(y) + 24
  const { data: modules, size } = encode(text.url, { ecc: 'M', border: QUIET_ZONE })
  const code = { x: right - size * MODULE, y, size: size * MODULE, modules }
  const noteX = MARGIN + LOGO + 12
  const noteWidth = code.x - 24 - noteX
  const notes = [text.credit, text.asOf].filter((note) => note !== null)
  const noteHeight = notes.reduce(
    (height, note) => height + wrap(note, 'meta', noteWidth, measure).length * FACES.meta.leading,
    FACES.name.leading,
  )
  const middle = y + code.size / 2
  const logo = { x: MARGIN, y: middle - LOGO / 2, size: LOGO }
  notes.reduce(
    (top, note) => write(note, noteX, top, 'meta', 'muted-foreground', noteWidth),
    write(text.site, noteX, middle - noteHeight / 2, 'name', 'foreground', noteWidth),
  )
  return { width, height: y + code.size + MARGIN, texts, lines, blocks, logo, code }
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
  picks: ReadonlySet<string> | null,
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

  const measure: Measure = (value, face) => {
    context.font = font(face)
    return context.measureText(value).width
  }
  const layout = layoutTimetableImage(floors, text, measure, picks)
  // Resizing a canvas resets its context, so the drawing state is set after it.
  canvas.width = layout.width * SCALE
  canvas.height = layout.height * SCALE
  context.scale(SCALE, SCALE)
  const ink = darkTokens()
  context.fillStyle = ink('background')
  context.fillRect(0, 0, layout.width, layout.height)
  context.fillStyle = ink('border')
  for (const { x1, x2, y } of layout.lines) context.fillRect(x1, y, x2 - x1, 1)
  const bookmark = new Path2D(BOOKMARK_PATH)
  for (const { x, y, width, height } of layout.blocks) {
    context.fillStyle = ink('foreground')
    context.beginPath()
    context.roundRect(x, y, width, height, 6)
    context.fill()
    context.save()
    context.translate(x + width - BOOKMARK - 3, y + 2)
    context.scale(BOOKMARK / 24, BOOKMARK / 24)
    context.fillStyle = ink('background')
    context.fill(bookmark)
    context.restore()
  }
  context.textBaseline = 'middle'
  for (const { text: value, x, y, face, ink: color } of layout.texts) {
    context.font = font(face)
    context.fillStyle = ink(color)
    context.fillText(value, x, y + FACES[face].leading / 2)
  }
  context.drawImage(logo, layout.logo.x, layout.logo.y, layout.logo.size, layout.logo.size)
  // Dark on white in every theme: many readers fail on a light code on a dark ground.
  const { code } = layout
  context.fillStyle = 'white'
  context.fillRect(code.x, code.y, code.size, code.size)
  context.fillStyle = 'black'
  code.modules.forEach((row, rowIndex) =>
    row.forEach((dark, column) => {
      if (dark)
        context.fillRect(code.x + column * MODULE, code.y + rowIndex * MODULE, MODULE, MODULE)
    }),
  )

  return new Promise((resolve, reject) =>
    canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error('No image'))), 'image/png'),
  )
}
