-- Reference SQL schema for MySQL / TiDB (Hibernate ddl-auto=update also creates/updates columns cleanly)
CREATE DATABASE IF NOT EXISTS cinematic_bgm CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE cinematic_bgm;

CREATE TABLE IF NOT EXISTS users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    email VARCHAR(120) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS used_fingerprints (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    fingerprint_hash CHAR(64) NOT NULL UNIQUE,
    fingerprint TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS compositions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    title VARCHAR(120) NOT NULL,
    stem VARCHAR(80) NOT NULL,
    fingerprint_hash CHAR(64) NOT NULL,
    fingerprint TEXT NOT NULL,
    notes_input VARCHAR(120) NOT NULL,
    bpm INT NOT NULL,
    mood VARCHAR(20) NOT NULL,
    bars INT NOT NULL,
    motif_enabled BOOLEAN NOT NULL,
    motif_length INT NOT NULL,
    motif_variation INT NOT NULL,
    add_strings BOOLEAN NOT NULL,
    add_cello BOOLEAN NOT NULL,
    add_pads BOOLEAN NOT NULL,
    add_bass BOOLEAN NOT NULL,
    total_notes INT NOT NULL,
    duration_seconds DOUBLE NOT NULL,
    arrangement_json LONGTEXT NOT NULL,
    is_favourite BOOLEAN DEFAULT FALSE,
    is_selected BOOLEAN DEFAULT FALSE,
    batch_id VARCHAR(64) NULL,
    variation_label VARCHAR(120) NULL,
    parent_composition_id BIGINT NULL,
    refinement_note VARCHAR(240) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_comp_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    INDEX idx_comp_user_created (user_id, created_at DESC),
    INDEX idx_comp_user_batch (user_id, batch_id)
);

-- Safe additive upgrade statements for pre-existing deployments:
-- ALTER TABLE compositions ADD COLUMN IF NOT EXISTS is_favourite BOOLEAN DEFAULT FALSE;
-- ALTER TABLE compositions ADD COLUMN IF NOT EXISTS is_selected BOOLEAN DEFAULT FALSE;
-- ALTER TABLE compositions ADD COLUMN IF NOT EXISTS batch_id VARCHAR(64) NULL;
-- ALTER TABLE compositions ADD COLUMN IF NOT EXISTS variation_label VARCHAR(120) NULL;
-- ALTER TABLE compositions ADD COLUMN IF NOT EXISTS parent_composition_id BIGINT NULL;
-- ALTER TABLE compositions ADD COLUMN IF NOT EXISTS refinement_note VARCHAR(240) NULL;
