CREATE TABLE IF NOT EXISTS community_family_follows (
    user_id INTEGER NOT NULL,
    notice_id INTEGER NOT NULL,
    building VARCHAR(24) NOT NULL,
    title VARCHAR(255) NOT NULL,
    signature VARCHAR(64) NOT NULL,
    revision CHAR(36) NOT NULL,
    relayed_revision CHAR(36),
    relayed_at VARCHAR(40),
    PRIMARY KEY (user_id, notice_id, building),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (notice_id) REFERENCES community_notices(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
