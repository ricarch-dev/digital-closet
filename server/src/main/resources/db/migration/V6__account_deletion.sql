CREATE TABLE account_deletion_requests (
    owner_id TEXT PRIMARY KEY NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    requested_at INTEGER NOT NULL,
    not_before INTEGER NOT NULL,
    retry_after INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX account_deletion_retry_idx ON account_deletion_requests(retry_after, not_before);
