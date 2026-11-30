CREATE TABLE IF NOT EXISTS community_brief_corrections (
    notice_id BIGINT NOT NULL,
    version INT NOT NULL,
    prior_attempt CHAR(32) NOT NULL,
    replacement_attempt CHAR(32) NOT NULL,
    source_paragraph INT NOT NULL,
    what_was_wrong VARCHAR(240) NOT NULL,
    current_instruction VARCHAR(500) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    staff_id BIGINT NOT NULL,
    PRIMARY KEY (notice_id, version, prior_attempt)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
