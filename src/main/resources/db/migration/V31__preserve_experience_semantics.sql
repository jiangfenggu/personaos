-- Old collectors rewrote prompts/window parameters. Their success statistics do not
-- prove that the rewritten template ever ran; keep them as observations only.
ALTER TABLE procedural_memory ADD COLUMN semantics_version INT NOT NULL DEFAULT 1;
ALTER TABLE procedural_memory ADD COLUMN goal_hash VARCHAR(64);
ALTER TABLE procedural_memory ADD COLUMN reuse_note TEXT;
UPDATE procedural_memory SET confirmed=FALSE,reusable=FALSE,version=version+1,
    reuse_note='LEGACY_REWRITTEN_TEMPLATE: requires a new execution under exact semantics'
WHERE schema_version=2;
DROP INDEX uq_procedural_owned_path;
CREATE UNIQUE INDEX uq_procedural_owned_goal_path ON procedural_memory(owner_id,task_type,goal_hash,path_hash)
    WHERE path_hash IS NOT NULL AND goal_hash IS NOT NULL;
