CREATE TABLE IF NOT EXISTS members (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 family_code VARCHAR(32) NOT NULL,
 device_id VARCHAR(64) NOT NULL,
 name VARCHAR(80) NOT NULL,
 lat DOUBLE NULL, lng DOUBLE NULL, battery INT NULL,
 status VARCHAR(32) NOT NULL DEFAULT 'ok',
 updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 UNIQUE KEY uniq_member (family_code, device_id)
);

-- v1.2: live screen frame relay (only newest frame per sharer is kept).
-- frame.php / photo.php also create these tables automatically if missing.
CREATE TABLE IF NOT EXISTS live_frames (
 family_code VARCHAR(32) NOT NULL, device_id VARCHAR(64) NOT NULL,
 name VARCHAR(80) NOT NULL DEFAULT 'Family member',
 seq BIGINT NOT NULL DEFAULT 0, active TINYINT NOT NULL DEFAULT 0,
 image MEDIUMTEXT NULL,
 updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 PRIMARY KEY (family_code, device_id)
);

-- v1.2: shared photo sync (owner uploads, family downloads, owner deletes).
CREATE TABLE IF NOT EXISTS shared_photos (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 family_code VARCHAR(32) NOT NULL, device_id VARCHAR(64) NOT NULL,
 name VARCHAR(80) NOT NULL DEFAULT 'Family member',
 photo_id VARCHAR(64) NOT NULL, image MEDIUMTEXT NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uniq_photo (family_code, device_id, photo_id)
);
