CREATE TABLE wishlist_items (
    id TEXT PRIMARY KEY NOT NULL,
    owner_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    category TEXT,
    piece TEXT,
    reason TEXT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('pending', 'added', 'discarded')),
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    CHECK ((category IS NOT NULL AND piece IS NULL) OR
           (category IS NULL AND piece IS NOT NULL))
);

CREATE INDEX wishlist_items_owner_idx ON wishlist_items(owner_id);
