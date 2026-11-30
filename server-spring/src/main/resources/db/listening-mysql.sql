CREATE TABLE IF NOT EXISTS community_listening_policies (
    notice_id INTEGER NOT NULL,
    version INTEGER NOT NULL,
    priority BOOLEAN NOT NULL,
    senior BOOLEAN NOT NULL,
    registration_until VARCHAR(10),
    expires_on VARCHAR(10),
    staff_id INTEGER NOT NULL,
    PRIMARY KEY (notice_id,version),
    FOREIGN KEY (notice_id,version) REFERENCES community_notice_versions (notice_id,version)
);

CREATE TABLE IF NOT EXISTS community_listening_recommendations (
    id INTEGER NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id INTEGER NOT NULL,
    notice_id INTEGER NOT NULL,
    completed BOOLEAN NOT NULL DEFAULT FALSE,
    FOREIGN KEY (user_id) REFERENCES users (id),
    FOREIGN KEY (notice_id) REFERENCES community_notices (id),
    KEY ix_listening_pending (user_id,completed,notice_id)
);

CREATE TABLE IF NOT EXISTS community_listening_requests (
    actor_id INTEGER NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    user_id INTEGER NOT NULL,
    notice_id INTEGER NOT NULL,
    recommendation_id INTEGER NOT NULL,
    PRIMARY KEY (actor_id,request_id),
    FOREIGN KEY (recommendation_id) REFERENCES community_listening_recommendations (id)
);

CREATE TABLE IF NOT EXISTS community_listening_receipts (
    user_id INTEGER NOT NULL,
    event_id INTEGER NOT NULL,
    event_version INTEGER NOT NULL,
    state_stamp VARCHAR(64) NOT NULL,
    PRIMARY KEY (user_id,event_id,event_version,state_stamp),
    FOREIGN KEY (user_id) REFERENCES users (id),
    FOREIGN KEY (event_id,event_version) REFERENCES community_notice_versions (notice_id,version)
);


create table if not exists community_listening_starts (
    user_id BIGINT not null,
    notice_id BIGINT not null,
    version INTEGER not null,
    building VARCHAR(20) not null,
    playback_key VARCHAR(100) not null,
    brief_attempt VARCHAR(32) not null,
    primary key (user_id,playback_key)
);
