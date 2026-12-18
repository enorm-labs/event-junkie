// Berlin's 23 pre-2001 districts (Bezirke as they stood from 1986 to 2000), not the 12 boroughs that
// replaced them: Kreuzberg and Friedrichshain, not Friedrichshain-Kreuzberg (#1307). Venues carry the
// canonical slug; the label is what users see. A town in fare zone C (Bernau, Falkensee, Hennigsdorf, Kleinmachnow, Königs Wusterhausen, Ludwigsfelde, Neuenhagen, Oranienburg, Potsdam, Schöneiche, Werder, Woltersdorf) is one more value,
// not its own districts: the scope reaches the VBB Berlin ABC fare zone (#6460). Static because the set is closed,
// and alphabetical because a dropdown of 35 is read, not scanned. Shared by the events filter and the venue list.

export interface District {
  slug: string
  label: string
}

export const DISTRICTS: readonly District[] = [
  { slug: 'bernau', label: 'Bernau' },
  { slug: 'charlottenburg', label: 'Charlottenburg' },
  { slug: 'falkensee', label: 'Falkensee' },
  { slug: 'friedrichshain', label: 'Friedrichshain' },
  { slug: 'hellersdorf', label: 'Hellersdorf' },
  { slug: 'hennigsdorf', label: 'Hennigsdorf' },
  { slug: 'hohenschoenhausen', label: 'Hohenschönhausen' },
  { slug: 'kleinmachnow', label: 'Kleinmachnow' },
  { slug: 'koenigs-wusterhausen', label: 'Königs Wusterhausen' },
  { slug: 'koepenick', label: 'Köpenick' },
  { slug: 'kreuzberg', label: 'Kreuzberg' },
  { slug: 'lichtenberg', label: 'Lichtenberg' },
  { slug: 'ludwigsfelde', label: 'Ludwigsfelde' },
  { slug: 'marzahn', label: 'Marzahn' },
  { slug: 'mitte', label: 'Mitte' },
  { slug: 'neuenhagen', label: 'Neuenhagen' },
  { slug: 'neukoelln', label: 'Neukölln' },
  { slug: 'oranienburg', label: 'Oranienburg' },
  { slug: 'pankow', label: 'Pankow' },
  { slug: 'potsdam', label: 'Potsdam' },
  { slug: 'prenzlauer-berg', label: 'Prenzlauer Berg' },
  { slug: 'reinickendorf', label: 'Reinickendorf' },
  { slug: 'schoeneberg', label: 'Schöneberg' },
  { slug: 'schoeneiche', label: 'Schöneiche' },
  { slug: 'spandau', label: 'Spandau' },
  { slug: 'steglitz', label: 'Steglitz' },
  { slug: 'tempelhof', label: 'Tempelhof' },
  { slug: 'tiergarten', label: 'Tiergarten' },
  { slug: 'treptow', label: 'Treptow' },
  { slug: 'wedding', label: 'Wedding' },
  { slug: 'weissensee', label: 'Weißensee' },
  { slug: 'werder', label: 'Werder (Havel)' },
  { slug: 'wilmersdorf', label: 'Wilmersdorf' },
  { slug: 'woltersdorf', label: 'Woltersdorf' },
  { slug: 'zehlendorf', label: 'Zehlendorf' },
]

const DISTRICT_LABELS: Record<string, string> = Object.fromEntries(
  DISTRICTS.map((d) => [d.slug, d.label]),
)

/** Maps a district slug to its display label, falling back to the raw slug if unknown. */
export function districtLabel(slug?: string | null): string {
  if (!slug) return ''
  return DISTRICT_LABELS[slug] ?? slug
}
