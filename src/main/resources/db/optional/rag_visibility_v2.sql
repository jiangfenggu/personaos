-- Run AFTER rag_pgvector.sql. Deliberately outside default Flyway: ordinary startup never needs pgvector.
-- Existing rows stay owner-private and owner-less; only authenticated management queries can see them.
ALTER TABLE rag_document ADD COLUMN IF NOT EXISTS owner_id VARCHAR(128);
ALTER TABLE rag_document ADD COLUMN IF NOT EXISTS visibility VARCHAR(24) NOT NULL DEFAULT 'OWNER_PRIVATE';
ALTER TABLE rag_document ADD COLUMN IF NOT EXISTS subject_type VARCHAR(32);
ALTER TABLE rag_document ADD COLUMN IF NOT EXISTS subject_id VARCHAR(128);
CREATE INDEX IF NOT EXISTS idx_rag_visibility ON rag_document(owner_id,visibility,subject_type,subject_id);
DO $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM pg_constraint WHERE conname='ck_rag_visibility') THEN
  ALTER TABLE rag_document ADD CONSTRAINT ck_rag_visibility CHECK (
    visibility IN ('OWNER_PRIVATE','OWNER_SHARED','SUBJECT_PRIVATE')
    AND (visibility<>'SUBJECT_PRIVATE' OR (subject_type IS NOT NULL AND subject_id IS NOT NULL AND owner_id IS NOT NULL)));
 END IF;
END $$;
