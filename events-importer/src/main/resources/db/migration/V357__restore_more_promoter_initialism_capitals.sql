-- Six more promoter rows the old de-shouter stored without their initialisms' capitals (#6664), after V356's four. Each
-- new name is the venue's credit as the normalizer now reads it: Admiralspalast "ATG Touring GmbH", Lindenpark
-- "LKC Babelsberg", Bürgerhaus Neuenhagen "Musikagent JMS GmbH", Huxleys "NTR Team presents", Gretchen
-- "MIND Enterprises GmbH (WF)", and SO36 "HFMN CREW", which a corrections-map entry reads as "HFMN Crew".
--
-- Keyed on slug, and the slug stays, so no link or follow moves. A name changed by hand since is left as it is.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

UPDATE promoter p
SET name = r.new_name
FROM (VALUES
    ('atg-touring', 'Atg Touring', 'ATG Touring'),
    ('lkc-babelsberg', 'Lkc Babelsberg', 'LKC Babelsberg'),
    ('musikagent-jms', 'Musikagent Jms', 'Musikagent JMS'),
    ('ntr-team', 'Ntr Team', 'NTR Team'),
    ('mind-enterprises', 'Mind Enterprises', 'MIND Enterprises'),
    ('hfmn-crew', 'Hfmn Crew', 'HFMN Crew')
) AS r (slug, old_name, new_name)
WHERE p.slug = r.slug
  AND p.name = r.old_name;
