CREATE TABLE IF NOT EXISTS community_resident_profiles (
    user_id INTEGER NOT NULL PRIMARY KEY,
    display_name VARCHAR(100) NOT NULL,
    senior BOOLEAN NOT NULL,
    building VARCHAR(24) NOT NULL,
    callback_phone VARCHAR(20) NOT NULL,
    primary_family_id INTEGER,
    FOREIGN KEY (user_id) REFERENCES users(id),
    FOREIGN KEY (primary_family_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS community_resident_links (
    senior_id INTEGER NOT NULL,
    family_id INTEGER NOT NULL,
    confirmed BOOLEAN NOT NULL,
    PRIMARY KEY (senior_id, family_id),
    FOREIGN KEY (senior_id) REFERENCES users(id),
    FOREIGN KEY (family_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS community_wechat_identities (
    app_id VARCHAR(64) NOT NULL,
    open_id VARCHAR(128) NOT NULL,
    user_id INTEGER NOT NULL,
    PRIMARY KEY (app_id, open_id),
    UNIQUE (app_id, user_id),
    FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

