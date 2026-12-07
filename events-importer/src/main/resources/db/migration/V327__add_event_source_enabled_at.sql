-- #5806: when a source was last enabled, so `importer.source.last_success` can start the stale
-- clock there instead of at a success from before the source was disabled.
-- A trigger, not application code: migrations and psql enable sources too (V302 enabled MAAYA).
-- No backfill: NULL means "enabled before this column existed", and the gauge ignores it.
ALTER TABLE event_source
    ADD COLUMN enabled_at TIMESTAMPTZ;

CREATE OR REPLACE FUNCTION set_event_source_enabled_at()
    RETURNS TRIGGER AS
$$
BEGIN
    IF NEW.enabled AND NOT OLD.enabled THEN
        NEW.enabled_at = now();
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_event_source_enabled_at
    BEFORE UPDATE OF enabled
    ON event_source
    FOR EACH ROW
EXECUTE FUNCTION set_event_source_enabled_at();
