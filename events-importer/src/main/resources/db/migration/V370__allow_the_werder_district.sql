-- Werder (Havel) joins as one more value of `venue.district`. A town in fare zone C is one value, named after the town in
-- lowercase ASCII, and the Scala Kulturpalast is the first venue there. `District.kt` holds the same set.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

-- The check is replaced by a wider one in the same transaction, so no guarantee is removed.
-- squawk-ignore ban-drop-constraint
ALTER TABLE venue DROP CONSTRAINT venue_district_valid;

ALTER TABLE venue
    ADD CONSTRAINT venue_district_valid
        CHECK (district IS NULL OR district IN (
            'bernau',
            'charlottenburg',
            'falkensee',
            'friedrichshain',
            'hellersdorf',
            'hennigsdorf',
            'hohenschoenhausen',
            'kleinmachnow',
            'koenigs-wusterhausen',
            'koepenick',
            'kreuzberg',
            'lichtenberg',
            'ludwigsfelde',
            'marzahn',
            'mitte',
            'neuenhagen',
            'neukoelln',
            'oranienburg',
            'pankow',
            'potsdam',
            'prenzlauer-berg',
            'reinickendorf',
            'schoeneberg',
            'schoeneiche',
            'spandau',
            'steglitz',
            'tempelhof',
            'tiergarten',
            'treptow',
            'wedding',
            'weissensee',
            'werder',
            'wilmersdorf',
            'woltersdorf',
            'zehlendorf'
        ));
