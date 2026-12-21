-- Dedicated schema for the Flowable BPM engine (ACT_* tables), kept separate
-- from the business schema (public) that holds users/thesis_topics/etc.
-- Idempotent: safe to run on every application startup.
CREATE SCHEMA IF NOT EXISTS flowable;
