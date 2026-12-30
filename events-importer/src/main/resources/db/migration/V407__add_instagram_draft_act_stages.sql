-- V407 — the floor each act of an Instagram draft plays (#7797).
--
-- One entry per entry of `acts`, in the same order, and NULL for an act the post gives no floor.
-- The whole array is NULL on a draft stored before this column existed.

ALTER TABLE instagram_draft
    ADD COLUMN act_stages TEXT[] CONSTRAINT instagram_draft_one_stage_per_act CHECK (act_stages IS NULL OR cardinality(act_stages) = cardinality(acts));
