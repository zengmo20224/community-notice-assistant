CREATE TABLE IF NOT EXISTS community_help (
    id CHAR(36) PRIMARY KEY,
    resident_id INTEGER NOT NULL,
    notice_id INTEGER NOT NULL,
    notice_version INTEGER NOT NULL,
    sources_signature CHAR(64) NOT NULL,
    notice_title VARCHAR(255) NOT NULL,
    recipient VARCHAR(8) NOT NULL,
    family_id INTEGER,
    family_name VARCHAR(100),
    question VARCHAR(500) NOT NULL,
    callback_phone VARCHAR(20),
    state VARCHAR(20) NOT NULL,
    staff_id INTEGER,
    reply VARCHAR(500),
    contacted_at VARCHAR(40),
    read_at VARCHAR(40),
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_help_templates (
    id CHAR(36) PRIMARY KEY,
    staff_id INTEGER NOT NULL,
    body VARCHAR(500) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_help_faq (
    id CHAR(36) PRIMARY KEY,
    notice_id INTEGER NOT NULL,
    notice_version INTEGER NOT NULL,
    sources_signature CHAR(64) NOT NULL,
    staff_id INTEGER NOT NULL,
    question VARCHAR(160) NOT NULL,
    answer VARCHAR(500) NOT NULL,
    published_at VARCHAR(40) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;



CREATE TABLE IF NOT EXISTS community_exam_events (
    notice_id INTEGER PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_exam_registrations (
    notice_id INTEGER NOT NULL,
    resident_id INTEGER NOT NULL,
    registered_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (notice_id,resident_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_help_exam_checks (
    help_id CHAR(36) PRIMARY KEY,
    status VARCHAR(16),
    verified_at VARCHAR(40),
    verification_id CHAR(36)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_help_listening (
    help_id CHAR(36) PRIMARY KEY,
    heard_at VARCHAR(40) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_help_rule_groups (
    id CHAR(36) PRIMARY KEY,
    notice_id INTEGER NOT NULL,
    notice_version INTEGER NOT NULL,
    sources_signature CHAR(64) NOT NULL,
    notice_title VARCHAR(255) NOT NULL,
    staff_id INTEGER NOT NULL,
    question VARCHAR(500) NOT NULL,
    reply VARCHAR(500),
    clarification_id INTEGER,
    created_at VARCHAR(40) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_help_rule_requests (
    help_id CHAR(36) PRIMARY KEY,
    group_id CHAR(36),
    FOREIGN KEY (help_id) REFERENCES community_help(id),
    FOREIGN KEY (group_id) REFERENCES community_help_rule_groups(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
