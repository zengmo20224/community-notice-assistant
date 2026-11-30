CREATE TABLE IF NOT EXISTS users (
    id INTEGER NOT NULL AUTO_INCREMENT, 
	username VARCHAR(80) NOT NULL, 
	email VARCHAR(120) NOT NULL, 
	password_hash VARCHAR(255) NOT NULL, 
	real_name VARCHAR(100), 
	phone VARCHAR(20), 
	department VARCHAR(100), 
	position VARCHAR(100), 
	is_active BOOLEAN, 
	role VARCHAR(20), 
	created_at VARCHAR(40), 
	updated_at VARCHAR(40), 
	last_login VARCHAR(40), 
	PRIMARY KEY (id),
    UNIQUE KEY ix_users_username (username),
    UNIQUE KEY ix_users_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_voice_usage (
    day DATE NOT NULL, 
	calls INTEGER NOT NULL, 
	PRIMARY KEY (day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_notice_imports (
    id INTEGER NOT NULL AUTO_INCREMENT, 
	owner_id INTEGER NOT NULL, 
	filename VARCHAR(180) NOT NULL, 
	content MEDIUMBLOB NOT NULL, 
	PRIMARY KEY (id), 
	FOREIGN KEY(owner_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_notices (
    id INTEGER NOT NULL AUTO_INCREMENT, 
	owner_id INTEGER NOT NULL, 
	revision INTEGER NOT NULL, 
	draft_version INTEGER NOT NULL, 
	published_version INTEGER, 
	last_publish_revision INTEGER, 
	withdrawn BOOLEAN NOT NULL, 
	parent_notice_id INTEGER, 
	PRIMARY KEY (id), 
	FOREIGN KEY(owner_id) REFERENCES users (id), 
	FOREIGN KEY(parent_notice_id) REFERENCES community_notices (id),
    KEY ix_community_notices_parent_notice_id (parent_notice_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_notice_versions (
    notice_id INTEGER NOT NULL, 
	version INTEGER NOT NULL, 
	title VARCHAR(160) NOT NULL, 
	category VARCHAR(40) NOT NULL, 
	issuer VARCHAR(160),
	effective_at VARCHAR(40),
	audience VARCHAR(80), 
	topic VARCHAR(80), 
	body TEXT NOT NULL, 
	summary TEXT NOT NULL, 
	explanation TEXT NOT NULL, 
	rules JSON NOT NULL, 
	source_file_id INTEGER, 
	parent_version INTEGER, 
	approved_by INTEGER, 
	published_at VARCHAR(40), 
	preview JSON, 
	PRIMARY KEY (notice_id, version), 
	FOREIGN KEY(notice_id) REFERENCES community_notices (id), 
	FOREIGN KEY(source_file_id) REFERENCES community_notice_imports (id), 
	FOREIGN KEY(approved_by) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_clarification_requests (
    id INTEGER NOT NULL AUTO_INCREMENT, 
	request_id VARCHAR(36) NOT NULL, 
	notice_id INTEGER NOT NULL, 
	notice_version INTEGER NOT NULL, 
	sources_signature VARCHAR(64) NOT NULL, 
	question VARCHAR(500) NOT NULL, 
	building VARCHAR(40) NOT NULL, 
	target_date VARCHAR(10) NOT NULL, 
	created_at VARCHAR(40) NOT NULL, 
	status VARCHAR(16) NOT NULL, 
	revision INTEGER NOT NULL, 
	merged_into_id INTEGER, 
	title VARCHAR(160), 
	standard_question VARCHAR(500), 
	answer TEXT, 
	citations JSON, 
	expires_on VARCHAR(10), 
	approved_by INTEGER, 
	published_at VARCHAR(40), 
	PRIMARY KEY (id), 
	FOREIGN KEY(notice_id, notice_version) REFERENCES community_notice_versions (notice_id, version), 
	UNIQUE (request_id), 
	FOREIGN KEY(merged_into_id) REFERENCES community_clarification_requests (id), 
	FOREIGN KEY(approved_by) REFERENCES users (id),
    KEY ix_community_clarification_requests_merged_into_id (merged_into_id),
    KEY ix_clarification_scope_status (notice_id, notice_version, sources_signature, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_clarification_reissues (
    source_id INTEGER PRIMARY KEY,
    replacement_id INTEGER NOT NULL UNIQUE,
    FOREIGN KEY (source_id) REFERENCES community_clarification_requests (id),
    FOREIGN KEY (replacement_id) REFERENCES community_clarification_requests (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_senior_briefs (
    notice_id INTEGER NOT NULL, 
	version INTEGER NOT NULL, 
	status VARCHAR(32) NOT NULL, 
	attempt VARCHAR(32) NOT NULL, 
	lease_until DOUBLE, 
	points JSON, 
	approved_by INTEGER, 
	PRIMARY KEY (notice_id, version), 
	FOREIGN KEY(notice_id, version) REFERENCES community_notice_versions (notice_id, version), 
	FOREIGN KEY(approved_by) REFERENCES users (id),
    KEY ix_senior_brief_queue (status, lease_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_senior_brief_approvals (
    id INTEGER NOT NULL AUTO_INCREMENT, 
	notice_id INTEGER NOT NULL, 
	version INTEGER NOT NULL, 
	attempt VARCHAR(32) NOT NULL, 
	points JSON NOT NULL, 
	approved_by INTEGER, 
	PRIMARY KEY (id), 
	FOREIGN KEY(notice_id, version) REFERENCES community_senior_briefs (notice_id, version), 
	FOREIGN KEY(approved_by) REFERENCES users (id),
    KEY ix_senior_brief_approval_scope (notice_id, version, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_clarification_dispositions (
    item_id INTEGER NOT NULL, 
	category VARCHAR(32) NOT NULL, 
	basis VARCHAR(1000) NOT NULL, 
	result VARCHAR(1000) NOT NULL, 
	updated_by INTEGER NOT NULL, 
	updated_at VARCHAR(40) NOT NULL, 
	PRIMARY KEY (item_id), 
	FOREIGN KEY(item_id) REFERENCES community_clarification_requests (id), 
	FOREIGN KEY(updated_by) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_qa_records (
    id INTEGER NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id INTEGER,
    notice_id INTEGER NOT NULL,
    version INTEGER NOT NULL,
    question VARCHAR(500) NOT NULL,
    answer TEXT NOT NULL,
    status VARCHAR(40) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    FOREIGN KEY(notice_id,version) REFERENCES community_notice_versions(notice_id,version),
    FOREIGN KEY(user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_qa_cache (
    cache_key VARCHAR(64) NOT NULL PRIMARY KEY,
    response TEXT NOT NULL,
    valid_until BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_migrations (migration_key VARCHAR(80) NOT NULL PRIMARY KEY, imported_at VARCHAR(40) NOT NULL, row_counts JSON NOT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS community_qa_evidence (record_id INTEGER NOT NULL PRIMARY KEY, citations TEXT NOT NULL, FOREIGN KEY(record_id) REFERENCES community_qa_records(id));

CREATE TABLE IF NOT EXISTS community_service_events (
    id INTEGER NOT NULL AUTO_INCREMENT PRIMARY KEY,
    base_notice_id INTEGER NOT NULL,
    source_notice_id INTEGER NOT NULL,
    source_version INTEGER NOT NULL,
    paragraph INTEGER NOT NULL,
    item VARCHAR(100) NOT NULL,
    building VARCHAR(40) NOT NULL,
    status VARCHAR(20) NOT NULL,
    effective_from VARCHAR(10) NOT NULL,
    effective_to VARCHAR(10) NOT NULL,
    rescheduled_to VARCHAR(10) NOT NULL,
    evidence TEXT NOT NULL,
    approved_by INTEGER NOT NULL,
    published_at VARCHAR(40) NOT NULL,
    withdrawn_by INTEGER,
    withdrawn_at VARCHAR(40),
    FOREIGN KEY(base_notice_id) REFERENCES community_notices(id),
    FOREIGN KEY(source_notice_id,source_version) REFERENCES community_notice_versions(notice_id,version),
    FOREIGN KEY(approved_by) REFERENCES users(id),
    FOREIGN KEY(withdrawn_by) REFERENCES users(id),
    KEY ix_community_service_scope(base_notice_id,building,item,effective_from)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
