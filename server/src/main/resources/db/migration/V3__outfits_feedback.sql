CREATE UNIQUE INDEX garments_owner_id_unique ON garments(owner_id, id);

CREATE TABLE outfits (
    id TEXT PRIMARY KEY NOT NULL,
    owner_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    occasion TEXT,
    style TEXT,
    status TEXT NOT NULL CHECK (status IN ('generated', 'saved', 'worn', 'discarded')),
    combo_signature TEXT NOT NULL,
    explanation TEXT NOT NULL,
    score INTEGER NOT NULL,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    UNIQUE (owner_id, id)
);

CREATE TABLE outfit_items (
    owner_id TEXT NOT NULL,
    outfit_id TEXT NOT NULL,
    garment_id TEXT NOT NULL,
    position INTEGER NOT NULL,
    PRIMARY KEY (outfit_id, position),
    UNIQUE (outfit_id, garment_id),
    FOREIGN KEY (owner_id, outfit_id) REFERENCES outfits(owner_id, id) ON DELETE CASCADE,
    FOREIGN KEY (owner_id, garment_id) REFERENCES garments(owner_id, id)
);

CREATE TABLE outfit_feedback (
    id TEXT PRIMARY KEY NOT NULL,
    owner_id TEXT NOT NULL,
    outfit_id TEXT NOT NULL,
    garment_id TEXT,
    combo_signature TEXT NOT NULL,
    signal TEXT NOT NULL CHECK (signal IN ('LIKE', 'DISLIKE', 'WORN', 'NEVER_SUGGEST_AGAIN')),
    created_at INTEGER NOT NULL,
    FOREIGN KEY (owner_id, outfit_id) REFERENCES outfits(owner_id, id) ON DELETE CASCADE,
    FOREIGN KEY (owner_id, garment_id) REFERENCES garments(owner_id, id)
);

CREATE INDEX outfits_owner_status_idx ON outfits(owner_id, status);
CREATE INDEX outfit_feedback_owner_idx ON outfit_feedback(owner_id);
