/**
 * What every admin API module shares: the generated types, the page envelope, the error check and the
 * GET helpers. The importer answers a refused request with an RFC 9457 Problem Detail (`GlobalExceptionHandler.kt`).
 */
import type { components } from '@/api/schema'

/**
 * A body the importer's OpenAPI document names. `schema.d.ts` is generated from it by
 * `scripts/api-schema-parity.sh importer`, and CI fails when the two disagree (#5730).
 */
export type Schema<Name extends keyof components['schemas']> = components['schemas'][Name]

/** [T] with no optional field, in every nested object and list too. */
type Written<T> = T extends readonly (infer E)[]
  ? Written<E>[]
  : T extends object
    ? { [K in keyof T]-?: Written<T[K]> }
    : T

/**
 * A response body. The document marks a nullable field optional, but the importer writes every
 * field, null included, so a read never lacks one. A request body stays a [Schema]: a field left
 * out of it means something.
 */
export type Answer<Name extends keyof components['schemas']> = Written<Schema<Name>>

/**
 * [values] as a list of the union [T]. A value [T] lacks, or a member of [T] the list leaves out, is
 * a compile error, so a select built from the list offers every value the importer accepts.
 */
export function everyMember<T extends string>() {
  return <const V extends readonly T[]>(
    values: V &
      (Exclude<T, V[number]> extends never ? unknown : { missing: Exclude<T, V[number]> }),
  ): V => values
}

/** The fields of the importer's `PageResponse` this app reads. */
export interface Page<T> {
  content: T[]
  totalElements: number
  totalPages: number
}

interface ProblemDetail {
  detail?: unknown
  errors?: { field?: unknown; message?: unknown }[]
}

/** The `detail` of a Problem Detail, with the field errors a failed validation lists. */
function problemText(body: ProblemDetail): string | null {
  const detail = typeof body.detail === 'string' ? body.detail : null
  const fields = Array.isArray(body.errors)
    ? body.errors.map((e) => `${String(e.field)}: ${String(e.message)}`)
    : []
  if (fields.length === 0) return detail
  return `${detail ?? 'Validation failed'} (${fields.join('; ')})`
}

/** [response] when it is a success. Else an error naming [what], the status and the Problem Detail. */
export async function failOnError(response: Response, what: string): Promise<Response> {
  if (response.ok) return response
  const detail = await response
    .json()
    .then((body: ProblemDetail) => problemText(body))
    .catch(() => null)
  throw new Error(`${what}: HTTP ${response.status}${detail ? ` — ${detail}` : ''}`)
}

export async function getJson<T>(url: string, fetchFn: typeof fetch = fetch): Promise<T> {
  const response = await fetchFn(url, { headers: { Accept: 'application/json' } })
  await failOnError(response, `GET ${url}`)
  return (await response.json()) as T
}

/** The importer caps a page at 100, whatever `size` asks for. */
export const PAGE_SIZE = 100
const MAX_PAGES = 50

export interface AllPagesQuery<T> {
  /** The `sort` parameter, as `name,asc`. */
  sort: string
  /** What the rows are, for the error of a partial listing. */
  noun: string
  /** A row that moves between pages while they are read is kept once. */
  key: (row: T) => unknown
}

/**
 * Every row of [path]. Pages until `totalElements` is reached and refuses a partial listing, as
 * `scripts/force-import.py` does: one page reads as a complete list (#2595).
 */
export async function fetchAllPages<T>(
  path: string,
  { sort, noun, key }: AllPagesQuery<T>,
  fetchFn: typeof fetch = fetch,
): Promise<T[]> {
  const byKey = new Map<unknown, T>()
  let total = 0
  for (let page = 0; page < MAX_PAGES; page++) {
    const response = await fetchFn(`${path}?page=${page}&size=${PAGE_SIZE}&sort=${sort}`, {
      headers: { Accept: 'application/json' },
    })
    await failOnError(response, `GET ${path} page ${page}`)
    const body = (await response.json()) as Page<T>
    total = body.totalElements
    for (const row of body.content) byKey.set(key(row), row)
    if (body.content.length === 0 || byKey.size >= total) break
  }
  if (byKey.size !== total) {
    throw new Error(`Read ${byKey.size} of ${total} ${noun}. A partial listing is not shown.`)
  }
  return [...byKey.values()]
}
