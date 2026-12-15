-- Klubhaus Ludwigsfelde credits "HC Hainich Concerts GmbH" and "WWF Ludwigsfelde e.V.", and the de-shouter stored
-- `Hc Hainich` and `Wwf Ludwigsfelde` (#6627). A promoter name with a lowercase letter now keeps its capitals. A row keeps
-- the name whichever import minted it, so the code fix alone changes nothing that exists.
--
-- Keyed on slug, and the slug stays, so no link or follow moves. A name changed by hand since is left as it is.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

UPDATE promoter p
SET name = r.new_name
FROM (VALUES
    ('hc-hainich', 'Hc Hainich', 'HC Hainich'),
    ('lc-live-concerts', 'Lc Live-Concerts', 'LC Live-Concerts'),
    ('mlb-mango', 'Mlb Mango', 'MLB Mango'),
    ('wwf-ludwigsfelde', 'Wwf Ludwigsfelde', 'WWF Ludwigsfelde')
) AS r (slug, old_name, new_name)
WHERE p.slug = r.slug
  AND p.name = r.old_name;
