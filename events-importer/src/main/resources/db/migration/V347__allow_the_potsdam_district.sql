-- Potsdam joins the 23 pre-2001 Berlin districts as one more value of `venue.district` (#6460). The scope reaches the
-- VBB Berlin ABC fare zone, and Waschhaus is the first venue in Potsdam. `District.kt` holds the same set.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

-- The check is replaced by a wider one in the same transaction, so no guarantee is removed.
-- squawk-ignore ban-drop-constraint
ALTER TABLE venue DROP CONSTRAINT venue_district_valid;

ALTER TABLE venue
    ADD CONSTRAINT venue_district_valid
        CHECK (district IS NULL OR district IN (
            'charlottenburg',
            'friedrichshain',
            'hellersdorf',
            'hohenschoenhausen',
            'koepenick',
            'kreuzberg',
            'lichtenberg',
            'marzahn',
            'mitte',
            'neukoelln',
            'pankow',
            'potsdam',
            'prenzlauer-berg',
            'reinickendorf',
            'schoeneberg',
            'spandau',
            'steglitz',
            'tempelhof',
            'tiergarten',
            'treptow',
            'wedding',
            'weissensee',
            'wilmersdorf',
            'zehlendorf'
        ));
