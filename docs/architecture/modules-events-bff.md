# Modules — events-bff

The application modules and the dependencies between them, as Spring Modulith reads them.

**This diagram is generated.** Do not edit it by hand. Rewrite it with `./gradlew updateModuleDiagrams`.

<!-- generated: module diagram -->

```mermaid
flowchart TD
    account["account"]
    artist["artist"]
    common["common «open»"]
    counter["counter"]
    event["event"]
    feed["feed"]
    festival["festival"]
    genretag["genretag"]
    image["image"]
    licence["licence"]
    mail["mail"]
    meta["meta"]
    musicbrainz["musicbrainz"]
    promoter["promoter"]
    push["push"]
    search["search"]
    sitemap["sitemap"]
    sourcelicence["sourcelicence"]
    venue["venue"]
    weather["weather"]

    account --> common
    account --> event
    account --> feed
    account --> mail
    account --> musicbrainz
    account --> push
    artist --> common
    artist --> image
    counter --> common
    event --> artist
    event --> common
    event --> counter
    event --> festival
    event --> genretag
    event --> image
    event --> licence
    event --> promoter
    event --> sourcelicence
    event --> venue
    event --> weather
    feed --> common
    feed --> event
    feed --> venue
    festival --> common
    genretag --> common
    mail --> common
    musicbrainz --> common
    promoter --> common
    promoter --> image
    search --> artist
    search --> common
    search --> counter
    search --> event
    search --> promoter
    search --> venue
    sitemap --> common
    sourcelicence --> licence
    venue --> common
    venue --> image
    weather --> common
```

<!-- /generated: module diagram -->
