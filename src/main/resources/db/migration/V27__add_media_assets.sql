CREATE TABLE media_asset (
    id VARCHAR(64) PRIMARY KEY,owner_id VARCHAR(128) NOT NULL,content_piece_id BIGINT NOT NULL REFERENCES content_piece(id),
    title TEXT NOT NULL,media_type VARCHAR(64) NOT NULL,size_bytes BIGINT NOT NULL,sha256 VARCHAR(64) NOT NULL,
    storage_key VARCHAR(128) NOT NULL,storage_mode VARCHAR(16) NOT NULL,duration_seconds INT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK(size_bytes>0 AND size_bytes<=104857600),CHECK(storage_mode IN ('filesystem','s3'))
);
CREATE INDEX idx_media_asset_owner_created ON media_asset(owner_id,created_at,id);
