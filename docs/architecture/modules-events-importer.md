# Modules — events-importer

The application modules and the dependencies between them, as Spring Modulith reads them.

**This diagram is generated.** Do not edit it by hand. Rewrite it with `./gradlew updateModuleDiagrams`.

<!-- generated: module diagram -->

```mermaid
flowchart TD
    account["account"]
    ai["ai"]
    artist["artist"]
    common["common «open»"]
    counter["counter"]
    dataquality["dataquality"]
    discogs["discogs"]
    enrichment["enrichment"]
    event["event"]
    festival["festival"]
    genretag["genretag"]
    image["image"]
    importing["importing"]
    instagram["instagram"]
    licence["licence"]
    musicbrainz["musicbrainz"]
    popularity["popularity"]
    promoter["promoter"]
    scraper["scraper"]
    slug["slug"]
    transit["transit"]
    translation["translation"]
    venue["venue"]
    venuecheck["venuecheck"]
    wikimedia["wikimedia"]

    account --> common
    artist --> common
    artist --> slug
    counter --> common
    dataquality --> ai
    dataquality --> common
    dataquality --> event
    dataquality --> image
    dataquality --> importing
    dataquality --> scraper
    discogs --> artist
    discogs --> common
    discogs --> musicbrainz
    enrichment --> account
    enrichment --> artist
    enrichment --> common
    enrichment --> discogs
    enrichment --> musicbrainz
    enrichment --> scraper
    enrichment --> wikimedia
    event --> artist
    event --> common
    event --> festival
    event --> genretag
    event --> promoter
    event --> slug
    event --> venue
    festival --> common
    festival --> slug
    genretag --> common
    image --> common
    image --> scraper
    importing --> artist
    importing --> common
    importing --> enrichment
    importing --> event
    importing --> festival
    importing --> genretag
    importing --> licence
    importing --> musicbrainz
    importing --> promoter
    importing --> scraper
    importing --> slug
    importing --> translation
    importing --> venue
    importing --> wikimedia
    instagram --> ai
    instagram --> common
    musicbrainz --> artist
    musicbrainz --> common
    popularity --> common
    promoter --> common
    promoter --> slug
    scraper --> common
    scraper --> event
    scraper --> genretag
    scraper --> licence
    scraper --> slug
    slug --> common
    transit --> common
    translation --> ai
    translation --> common
    translation --> event
    venue --> common
    venue --> slug
    venuecheck --> common
    venuecheck --> scraper
    wikimedia --> common
```

<!-- /generated: module diagram -->
