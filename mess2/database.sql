-- ============================================================================
-- মেসের হিসাব (Messer Hisab) — MySQL / MariaDB Database Schema
-- Compatible with phpMyAdmin and MySQL / MariaDB CLI (InnoDB, utf8mb4)
-- ============================================================================

-- Create database if needed (uncomment if running with sufficient privileges):
-- CREATE DATABASE IF NOT EXISTS `messer_hisab`
--   CHARACTER SET utf8mb4
--   COLLATE utf8mb4_unicode_ci;
-- USE `messer_hisab`;

CREATE TABLE IF NOT EXISTS `app_backups` (
    `id` INT NOT NULL PRIMARY KEY,
    `backup_filename` VARCHAR(255) NOT NULL,
    `backup_json` LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
    `updated_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY `uq_app_backups_filename` (`backup_filename`),
    CONSTRAINT `chk_app_backups_single_row` CHECK (`id` = 1)
) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_unicode_ci
  COMMENT='Stores the single active JSON backup (MesserHisab_Backup.json) for Messer Hisab';
