import { describe, expect, it } from 'vitest'

import { parseDescription, parseLine } from '@/lib/formattedDescription'

const plain = (text: string) => ({ text, bold: false, italic: false })
const bold = (text: string) => ({ text, bold: true, italic: false })
const italic = (text: string) => ({ text, bold: false, italic: true })
const both = (text: string) => ({ text, bold: true, italic: true })

describe('parseLine', () => {
  it('reads bold and italic', () => {
    expect(parseLine('The **electro** series, _since 2016_.')).toEqual([
      plain('The '),
      bold('electro'),
      plain(' series, '),
      italic('since 2016'),
      plain('.'),
    ])
  })

  it('reads both nestings as bold italic', () => {
    expect(parseLine('**_one_** and _**two**_')).toEqual([both('one'), plain(' and '), both('two')])
  })

  it('leaves what is not a marker pair as text', () => {
    for (const text of [
      'file_name',
      '________',
      '2*3**4',
      '_ spaced _',
      '**unclosed',
      'Tickets ** limited',
    ]) {
      expect(parseLine(text)).toEqual([plain(text)])
    }
  })

  // #6155: a genitive glued to a span closed nothing, and the next span's end turned the sentence bold.
  it('never reads a bold span across another bold marker', () => {
    expect(parseLine('dies **_EPICA_**s Kraft, **mehr**.')).toEqual([
      plain('dies **'),
      italic('EPICA'),
      plain('**s Kraft, '),
      bold('mehr'),
      plain('.'),
    ])
  })

  it('keeps markup-looking text as text, never as HTML', () => {
    expect(parseLine('<script>alert(1)</script> **<b>x</b>**')).toEqual([
      plain('<script>alert(1)</script> '),
      bold('<b>x</b>'),
    ])
  })
})

describe('parseDescription', () => {
  it('puts a heading right above the paragraph after its blank line', () => {
    expect(parseDescription('## Aquabahn\n\nElectro series.\n\n## Mechatronica\n\nLabel.')).toEqual(
      [
        { heading: [plain('Aquabahn')], lines: [[plain('Electro series.')]] },
        { heading: [plain('Mechatronica')], lines: [[plain('Label.')]] },
      ],
    )
  })

  it('reads a heading with its lines directly below it', () => {
    expect(parseDescription('## Line-up\nAct One\nAct Two')).toEqual([
      { heading: [plain('Line-up')], lines: [[plain('Act One')], [plain('Act Two')]] },
    ])
  })

  it('keeps plain text as paragraphs of lines, as before', () => {
    expect(parseDescription('One\nTwo\n\nThree')).toEqual([
      { heading: null, lines: [[plain('One')], [plain('Two')]] },
      { heading: null, lines: [[plain('Three')]] },
    ])
  })

  it('keeps a heading at the end on its own', () => {
    expect(parseDescription('Text\n\n## Last')).toEqual([
      { heading: null, lines: [[plain('Text')]] },
      { heading: [plain('Last')], lines: [] },
    ])
  })
})
