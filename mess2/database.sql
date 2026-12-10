-- ============================================================================
-- মেসের হিসাব V2 (Messer Hisab) — Aiven MySQL / MariaDB Schema
-- ============================================================================
-- Single-record backup storage table shared by the Android app (direct TLS write)
-- and the read-only PHP website (`get-backup.php` TLS read).
--
-- Note: The Android app also attempts to run `CREATE TABLE IF NOT EXISTS app_backups`
-- automatically on first connection when its database user has CREATE privilege.
-- You can also import this file directly into your Aiven MySQL database.
-- ============================================================================

CREATE TABLE IF NOT EXISTS `app_backups` (
    `id` INT NOT NULL PRIMARY KEY,
    `backup_filename` VARCHAR(255) NOT NULL,
    `backup_json` LONGTEXT NOT NULL,
    `updated_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY `uniq_backup_filename` (`backup_filename`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ============================================================================
-- Recommended Least-Privilege Database Users (Optional but Recommended)
-- ============================================================================
-- Replace `defaultdb` with your Aiven database name and choose strong passwords.
--
-- 1) Read-only user for the Website (`config.php`):
-- CREATE USER 'mess_web_reader'@'%' IDENTIFIED BY 'STRONG_READONLY_PASSWORD';
-- GRANT SELECT ON `defaultdb`.`app_backups` TO 'mess_web_reader'@'%';
--
-- 2) Restricted writer user for the Android App (Database Configuration screen):
-- CREATE USER 'mess_app_writer'@'%' IDENTIFIED BY 'STRONG_WRITER_PASSWORD';
-- GRANT SELECT, INSERT, UPDATE ON `defaultdb`.`app_backups` TO 'mess_app_writer'@'%';
-- (Optional: add CREATE on `defaultdb` if you want the app to auto-create the table)
-- FLUSH PRIVILEGES;
