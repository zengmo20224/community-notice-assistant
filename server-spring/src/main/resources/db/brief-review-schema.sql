CREATE TABLE IF NOT EXISTS community_brief_corrections (
    notice_id INTEGER NOT NULL,
    version INTEGER NOT NULL,
    prior_attempt TEXT NOT NULL,
    replacement_attempt TEXT NOT NULL,
    source_paragraph INTEGER NOT NULL,
    what_was_wrong TEXT NOT NULL,
    current_instruction TEXT NOT NULL,
    created_at TEXT NOT NULL,
    staff_id INTEGER NOT NULL,
    PRIMARY KEY (notice_id, version, prior_attempt)
);
