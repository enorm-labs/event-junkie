-- The festival an importer read off the venue's page, for a title that does not name it (#7416).
--
-- FestivalLinker links an event when a festival's match term is a whole word of its title. The Berliner Festspiele
-- title an event by the work it shows, and only the page's section names the festival (`/maerzmusik/programm/…`).
-- The importer writes that name here, and the linker matches the terms against it as well. Null for every other event.
--
-- Unqualified table name, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- before running this (ADR-004).
ALTER TABLE event
    ADD COLUMN festival_hint TEXT;
