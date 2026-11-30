-- Reference SQL schema for MySQL (Hibernate ddl-auto=update also creates/updates tables automatically)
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
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_comp_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    INDEX idx_comp_user_created (user_id, created_at DESC)
);
