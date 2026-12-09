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

  it('reads three lines with the same bullet as one list, under the line before them', () => {
    expect(parseDescription('Es spielen:\n- Anna\n- **Ben**\n- Cleo\nDanach Tanz.')).toEqual([
      {
        heading: null,
        lines: [[plain('Es spielen:')]],
        items: [[plain('Anna')], [bold('Ben')], [plain('Cleo')]],
      },
      { heading: null, lines: [[plain('Danach Tanz.')]] },
    ])
  })

  it('reads a bullet the venue typed as a list too', () => {
    expect(parseDescription('• Einlass 19:00\n• Beginn 20:00')).toEqual([
      { heading: null, lines: [], items: [[plain('Einlass 19:00')], [plain('Beginn 20:00')]] },
    ])
  })

  it('keeps a single bullet line, and lines with different bullets, as prose', () => {
    expect(parseDescription('Ein Abend\n- mit Gast\nund mehr.')).toEqual([
      { heading: null, lines: [[plain('Ein Abend')], [plain('- mit Gast')], [plain('und mehr.')]] },
    ])
    expect(parseDescription('- eins\n• zwei')).toEqual([
      { heading: null, lines: [[plain('- eins')], [plain('• zwei')]] },
    ])
  })

  it('puts a heading alone in its paragraph above the list after it', () => {
    expect(parseDescription('## Line-up\n\n- Anna\n- Ben')).toEqual([
      { heading: [plain('Line-up')], lines: [], items: [[plain('Anna')], [plain('Ben')]] },
    ])
  })

  it('never reads a hyphen with no space after it as a bullet', () => {
    expect(parseDescription('-20 % heute\n-20 % morgen')).toEqual([
      { heading: null, lines: [[plain('-20 % heute')], [plain('-20 % morgen')]] },
    ])
  })

  it('joins items with blank lines between them into one list', () => {
    expect(parseDescription('Zum Ablauf:\n- eins\n\n- zwei\n- drei\n\n- vier\n\nDanach.')).toEqual([
      {
        heading: null,
        lines: [[plain('Zum Ablauf:')]],
        items: [[plain('eins')], [plain('zwei')], [plain('drei')], [plain('vier')]],
      },
      { heading: null, lines: [[plain('Danach.')]] },
    ])
  })

  it('keeps a lone bullet paragraph between prose as prose', () => {
    expect(parseDescription('Vorher.\n\n- nur einer\n\nNachher.')).toEqual([
      { heading: null, lines: [[plain('Vorher.')]] },
      { heading: null, lines: [[plain('- nur einer')]] },
      { heading: null, lines: [[plain('Nachher.')]] },
    ])
  })
})
