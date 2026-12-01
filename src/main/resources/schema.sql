CREATE TABLE IF NOT EXISTS activity_snapshot (
    owner_id VARCHAR(100) NOT NULL,
    repository VARCHAR(200) NOT NULL,
    payload TEXT NOT NULL,
    synced_at VARCHAR(40) NOT NULL,
    incomplete BOOLEAN NOT NULL,
    PRIMARY KEY (owner_id, repository)
);

CREATE TABLE IF NOT EXISTS devpulse_task_state (
    owner_id VARCHAR(100) NOT NULL,
    task_id VARCHAR(250) NOT NULL,
    status VARCHAR(20) NOT NULL,
    expires_at VARCHAR(40),
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (owner_id, task_id)
);

CREATE TABLE IF NOT EXISTS devpulse_sync_event (
    id VARCHAR(64) PRIMARY KEY,
    source VARCHAR(30) NOT NULL,
    event_type VARCHAR(50) NOT NULL,
    repository VARCHAR(200) NOT NULL,
    status VARCHAR(20) NOT NULL,
    item_count INT NOT NULL,
    message VARCHAR(500) NOT NULL,
    created_at VARCHAR(40) NOT NULL
);
