/**
 * The fixtures `scripts/admin-screenshots.sh` serves against the generated schema: every object carries
 * every field its schema requires. A field the importer gained and the fixture lacks can throw in a
 * render, which leaves the page empty in a screenshot and passes every other test (#6768).
 *
 * Node, not jsdom: under jsdom `import.meta.url` is no file URL, so the files cannot be read.
 *
 * @vitest-environment node
 */
import { readFileSync, readdirSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

const FIXTURES = new URL('../../../screenshot-fixtures/', import.meta.url)
const SCHEMA = new URL('../schema.d.ts', import.meta.url)

interface Field {
  required: boolean
  /** The schema the field's value, or each item of its list, is, when it names one. */
  ref: string | null
}

/** `components.schemas` of `schema.d.ts`, as openapi-typescript writes it: one field per line. */
function parseSchemas(source: string): Map<string, Map<string, Field>> {
  const schemas = new Map<string, Map<string, Field>>()
  const lines = source.split('\n')
  const start = lines.indexOf('    schemas: {')
  let current: Map<string, Field> | null = null
  for (const line of lines.slice(start + 1)) {
    if (line.startsWith('    }')) break
    const open = /^ {8}(\w+): \{$/.exec(line)
    if (open?.[1]) {
      current = new Map()
      schemas.set(open[1], current)
      continue
    }
    const field = /^ {12}(\w+)(\??): (.*)$/.exec(line)
    if (current && field?.[1]) {
      const type = field[3] ?? ''
      current.set(field[1], {
        required: field[2] === '',
        ref: /^components\["schemas"\]\["(\w+)"\]/.exec(type)?.[1] ?? null,
      })
    }
  }
  return schemas
}

const schemas = parseSchemas(readFileSync(SCHEMA, 'utf8'))

type Shape = 'one' | 'list' | 'page'

/** Which schema each fixture holds, by its path under `screenshot-fixtures/`. `writes.json` holds rules. */
const FIXTURE_SCHEMAS: [RegExp, string, Shape][] = [
  [/^accounts\.json$/, 'AccountResponse', 'list'],
  [/^artist-popularity\/events\.json$/, 'EventTopAct', 'list'],
  [/^artists\.json$/, 'ArtistResponse', 'page'],
  [/^artists\/\d+\/musicbrainz-candidates\.json$/, 'MusicBrainzCandidateResponse', 'list'],
  [/^artists\/watched\.json$/, 'WatchedArtistResponse', 'list'],
  [/^data-quality\/suggestions\.json$/, 'EventSuggestionResponse', 'page'],
  [/^data-quality\/worklist\.json$/, 'WorklistResponse', 'one'],
  [/^data-quality\/worklist\/dismissals\.json$/, 'WorklistDismissalResponse', 'list'],
  [/^event-sources\.json$/, 'EventSourceResponse', 'page'],
  [/^events\.json$/, 'EventResponse', 'page'],
  [/^events\/\d+\.json$/, 'EventResponse', 'one'],
  [/^events\/\d+\/features\.json$/, 'EventFeaturesResponse', 'one'],
  [/^festivals\.json$/, 'FestivalResponse', 'page'],
  [/^instagram-drafts\.json$/, 'InstagramDraftResponse', 'page'],
  [/^instagram\/venues\.json$/, 'InstagramVenueResponse', 'list'],
  [/^promoters\.json$/, 'PromoterResponse', 'page'],
  [/^reports\.json$/, 'ReportedSubjectResponse', 'list'],
  [/^venues\.json$/, 'VenueResponse', 'page'],
  [/^venues\/\d+\.json$/, 'VenueResponse', 'one'],
  [/^venues\/\d+\/character-tags\.json$/, 'VenueCharacterTagResponse', 'list'],
  [/^venues\/manual\.json$/, 'ManualVenueResponse', 'list'],
  [/^venues\/needs-review\.json$/, 'NeedsReviewResponse', 'list'],
]

/** The required fields [value] lacks, as paths, in it and in every object it holds that names a schema. */
function missingFields(value: unknown, schemaName: string, path: string): string[] {
  const schema = schemas.get(schemaName)
  if (!schema) return [`${path}: no schema ${schemaName}`]
  if (typeof value !== 'object' || value === null) return []
  const row = value as Record<string, unknown>
  const missing: string[] = []
  for (const [name, field] of schema) {
    if (!(name in row)) {
      if (field.required) missing.push(`${path}.${name}`)
      continue
    }
    if (!field.ref) continue
    const held = row[name]
    const items = Array.isArray(held) ? held : [held]
    items.forEach((item, i) => {
      const at = Array.isArray(held) ? `${path}.${name}[${i}]` : `${path}.${name}`
      missing.push(...missingFields(item, field.ref ?? '', at))
    })
  }
  return missing
}

function rows(body: unknown, shape: Shape): unknown[] {
  if (shape === 'one') return [body]
  if (shape === 'list') return body as unknown[]
  return (body as { content: unknown[] }).content
}

const fixtureFiles = readdirSync(FIXTURES, { recursive: true, encoding: 'utf8' })
  .filter((file) => file.endsWith('.json') && file !== 'writes.json')
  .sort()

describe('screenshot fixtures', () => {
  it('finds the schema of every fixture file', () => {
    const unmapped = fixtureFiles.filter((file) => !FIXTURE_SCHEMAS.some(([re]) => re.test(file)))
    expect(unmapped).toEqual([])
  })

  it.each(fixtureFiles)('%s carries every field its schema requires', (file) => {
    const [, schemaName, shape] = FIXTURE_SCHEMAS.find(([re]) => re.test(file)) ?? []
    if (!schemaName || !shape) return
    const body: unknown = JSON.parse(readFileSync(new URL(file, FIXTURES), 'utf8'))
    const missing = rows(body, shape).flatMap((row, i) =>
      missingFields(row, schemaName, shape === 'one' ? '$' : `[${i}]`),
    )
    expect(missing).toEqual([])
  })

  it('describes an event in events/<id>.json as its row in events.json does', () => {
    const read = (file: string) =>
      JSON.parse(readFileSync(new URL(file, FIXTURES), 'utf8')) as Record<string, unknown>
    const listed = new Map(
      (read('events.json').content as Record<string, unknown>[]).map((row) => [row.id, row]),
    )
    const mismatches = fixtureFiles
      .filter((file) => /^events\/\d+\.json$/.test(file))
      .flatMap((file) => {
        const detail = read(file)
        const row = listed.get(detail.id)
        if (!row) return []
        return ['title', 'eventDate', 'venueId', 'status']
          .filter((field) => detail[field] !== row[field])
          .map((field) => `${file}.${field}: ${String(detail[field])} ≠ ${String(row[field])}`)
      })
    expect(mismatches).toEqual([])
  })
})
