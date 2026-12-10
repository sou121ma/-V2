<?php
declare(strict_types=1);

/**
 * মেসের হিসাব (Messer Hisab) — Backup Upload API
 * Endpoint: POST php/upload.php
 *
 * Responsibilities:
 * 1. Accept POST requests only.
 * 2. Authenticate Android app requests via API token (Authorization: Bearer / X-API-Token).
 * 3. Validate upload size, JSON syntax, expected filename (MesserHisab_Backup.json), and schema.
 * 4. Insert the first backup or replace the existing single backup row (id = 1) in MySQL.
 */

require_once __DIR__ . '/config.php';

if (strtoupper((string) ($_SERVER['REQUEST_METHOD'] ?? '')) !== 'POST') {
    header('Allow: POST');
    sendJsonResponse(405, [
        'success' => false,
        'code'    => 'METHOD_NOT_ALLOWED',
        'message' => 'Only POST requests are allowed.',
    ]);
}

enforceHttpsIfRequired();
requireValidApiToken();

// Enforce maximum payload size before parsing
$contentLength = isset($_SERVER['CONTENT_LENGTH']) ? (int) $_SERVER['CONTENT_LENGTH'] : 0;
if ($contentLength > MAX_UPLOAD_BYTES) {
    sendJsonResponse(413, [
        'success' => false,
        'code'    => 'PAYLOAD_TOO_LARGE',
        'message' => 'Backup JSON exceeds maximum allowed size.',
    ]);
}

$rawInput = file_get_contents('php://input', false, null, 0, MAX_UPLOAD_BYTES + 1);
if ($rawInput === false || trim($rawInput) === '') {
    sendJsonResponse(400, [
        'success' => false,
        'code'    => 'EMPTY_BODY',
        'message' => 'Request body is empty.',
    ]);
}

if (strlen($rawInput) > MAX_UPLOAD_BYTES) {
    sendJsonResponse(413, [
        'success' => false,
        'code'    => 'PAYLOAD_TOO_LARGE',
        'message' => 'Backup JSON exceeds maximum allowed size.',
    ]);
}

try {
    $decoded = json_decode($rawInput, true, 512, JSON_THROW_ON_ERROR);
} catch (JsonException $e) {
    sendJsonResponse(400, [
        'success' => false,
        'code'    => 'INVALID_JSON',
        'message' => 'Invalid JSON.',
    ]);
}

if (!is_array($decoded)) {
    sendJsonResponse(400, [
        'success' => false,
        'code'    => 'INVALID_JSON',
        'message' => 'Invalid JSON.',
    ]);
}

// Support envelope format { "filename": "MesserHisab_Backup.json", "backup": { ... } }
// as well as direct backup JSON with X-Backup-Filename header
if (array_key_exists('backup', $decoded)) {
    $filename = isset($decoded['filename']) ? trim((string) $decoded['filename']) : '';
    $backupData = $decoded['backup'];
} else {
    $filename = isset($_SERVER['HTTP_X_BACKUP_FILENAME'])
        ? trim((string) $_SERVER['HTTP_X_BACKUP_FILENAME'])
        : '';
    $backupData = $decoded;
}

if ($filename !== EXPECTED_BACKUP_FILENAME) {
    sendJsonResponse(400, [
        'success' => false,
        'code'    => 'INVALID_FILENAME',
        'message' => sprintf('Invalid backup filename. Expected "%s".', EXPECTED_BACKUP_FILENAME),
    ]);
}

$validationError = validateBackupStructure($backupData);
if ($validationError !== null) {
    sendJsonResponse(400, [
        'success' => false,
        'code'    => 'INVALID_BACKUP_SCHEMA',
        'message' => $validationError,
    ]);
}

// Re-encode cleanly to guarantee full UTF-8 JSON without truncation
try {
    $cleanBackupJson = json_encode(
        $backupData,
        JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_THROW_ON_ERROR
    );
} catch (JsonException $e) {
    sendJsonResponse(400, [
        'success' => false,
        'code'    => 'INVALID_JSON',
        'message' => 'Unable to encode backup JSON.',
    ]);
}

try {
    $pdo = getDatabaseConnection();

    // Single-record UPSERT: inserts on first upload (id = 1) and replaces on subsequent uploads
    $sql = 'INSERT INTO `app_backups` (`id`, `backup_filename`, `backup_json`, `updated_at`)
            VALUES (:id, :filename, :backup_json, CURRENT_TIMESTAMP)
            ON DUPLICATE KEY UPDATE
                `backup_filename` = VALUES(`backup_filename`),
                `backup_json`     = VALUES(`backup_json`),
                `updated_at`      = CURRENT_TIMESTAMP';

    $stmt = $pdo->prepare($sql);
    $stmt->execute([
        ':id'          => FIXED_BACKUP_ID,
        ':filename'    => EXPECTED_BACKUP_FILENAME,
        ':backup_json' => $cleanBackupJson,
    ]);

    $fetchStmt = $pdo->prepare(
        'SELECT `updated_at` FROM `app_backups` WHERE `id` = :id LIMIT 1'
    );
    $fetchStmt->execute([':id' => FIXED_BACKUP_ID]);
    $row = $fetchStmt->fetch();

    sendJsonResponse(200, [
        'success'   => true,
        'message'   => 'Backup uploaded successfully',
        'filename'  => EXPECTED_BACKUP_FILENAME,
        'updatedAt' => $row['updated_at'] ?? gmdate('Y-m-d H:i:s'),
    ]);
} catch (PDOException $e) {
    error_log('[MesserHisab] upload.php database error: ' . $e->getMessage());
    sendJsonResponse(500, [
        'success' => false,
        'code'    => 'DB_CONNECTION_FAILED',
        'message' => 'Database connection failed.',
    ]);
} catch (Throwable $e) {
    error_log('[MesserHisab] upload.php unexpected error: ' . $e->getMessage());
    sendJsonResponse(500, [
        'success' => false,
        'code'    => 'SERVER_ERROR',
        'message' => 'PHP API error.',
    ]);
}
