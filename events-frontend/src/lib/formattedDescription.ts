/**
 * The small Markdown subset a stored description may carry (#5857), read into blocks a template
 * renders: a `## ` heading line, `**bold**` and `_italic_`. Nothing else is markup, and nothing is
 * ever HTML: every piece of text ends up as a text node, so a `<script>` in a description is text.
 *
 * The marker rules match `DescriptionMarkup` in events-core: a pair counts only at a word edge,
 * around text that neither starts nor ends with a space or the marker, and never across a line.
 * Whatever does not parse stays as the characters it is.
 */

export interface Span {
  text: string
  bold: boolean
  italic: boolean
}

/** One line of a paragraph: its spans, in order. */
export type Line = Span[]

/** A paragraph's lines, optionally under a venue heading that sits right above it. */
export interface Block {
  heading: Line | null
  lines: Line[]
}

const HEADING = /^## (?=\S)/
const BOLD = /(?<![\p{L}\p{N}*])\*\*([^\s*](?:(?:(?!\*\*)[^\n])*?[^\s*])??)\*\*(?![\p{L}\p{N}*])/gu
const ITALIC = /(?<![\p{L}\p{N}_])_([^\s_](?:[^\n]*?[^\s_])??)_(?![\p{L}\p{N}_])/gu

type Marks = Omit<Span, 'text'>

/** The first marker pair in [text] from [from] that [marks] does not already apply; the earlier one wins. */
function nextPair(
  text: string,
  from: number,
  marks: Marks,
): { match: RegExpExecArray; bold: boolean } | null {
  const candidates: { match: RegExpExecArray; bold: boolean }[] = []
  for (const [pattern, bold] of [
    [BOLD, true],
    [ITALIC, false],
  ] as const) {
    if (bold ? marks.bold : marks.italic) continue
    pattern.lastIndex = from
    const match = pattern.exec(text)
    if (match) candidates.push({ match, bold })
  }
  return candidates.sort((a, b) => a.match.index - b.match.index)[0] ?? null
}

/** [line]'s spans. The outer pair is whichever opens first, so `**_x_**` and `_**x**_` both read as bold italic. */
export function parseLine(line: string, marks: Marks = { bold: false, italic: false }): Line {
  const spans: Span[] = []
  let last = 0
  for (let pair = nextPair(line, 0, marks); pair; pair = nextPair(line, last, marks)) {
    const { match, bold } = pair
    if (match.index > last) spans.push({ ...marks, text: line.slice(last, match.index) })
    spans.push(
      ...parseLine(match[1] ?? '', bold ? { ...marks, bold: true } : { ...marks, italic: true }),
    )
    last = match.index + match[0].length
  }
  if (last < line.length) spans.push({ ...marks, text: line.slice(last) })
  return spans
}

/** [text]'s paragraphs, split at blank lines. A heading line opens a block of its own, with the lines after it. */
export function parseDescription(text: string): Block[] {
  const blocks: Block[] = []
  for (const paragraph of text.split(/\n\s*\n/)) {
    let block: Block | null = null
    for (const raw of paragraph.split('\n')) {
      const line = raw.trim()
      if (!line) continue
      if (HEADING.test(line)) {
        if (block) blocks.push(block)
        block = { heading: parseLine(line.replace(HEADING, '')), lines: [] }
      } else if (block) {
        block.lines.push(parseLine(line))
      } else {
        block = { heading: null, lines: [parseLine(line)] }
      }
    }
    if (block) blocks.push(block)
  }
  return mergeHeadingWithNext(blocks)
}

/** A heading alone in its paragraph, as a blank line after it leaves it, joins the paragraph below. */
function mergeHeadingWithNext(blocks: Block[]): Block[] {
  const merged: Block[] = []
  for (let i = 0; i < blocks.length; i++) {
    const block = blocks[i]!
    const next = blocks[i + 1]
    if (block.heading && block.lines.length === 0 && next && !next.heading) {
      merged.push({ heading: block.heading, lines: next.lines })
      i++
    } else {
      merged.push(block)
    }
  }
  return merged
}
