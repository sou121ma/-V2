<?php
declare(strict_types=1);

/**
 * মেসের হিসাব (Messer Hisab) — Read-Only Backup Retrieval API
 * Endpoint: GET php/get-backup.php
 *
 * Responsibilities:
 * 1. Accept GET requests only (read-only public dashboard endpoint).
 * 2. Connect to MySQL using server-side credentials in config.php.
 * 3. Retrieve the single active backup record (id = 1, MesserHisab_Backup.json).
 * 4. Validate and return JSON data cleanly without exposing DB credentials or internals.
 */

require_once __DIR__ . '/config.php';

if (strtoupper((string) ($_SERVER['REQUEST_METHOD'] ?? '')) !== 'GET') {
    header('Allow: GET');
    sendJsonResponse(405, [
        'success' => false,
        'code'    => 'METHOD_NOT_ALLOWED',
        'message' => 'Only GET requests are allowed.',
    ]);
}

try {
    $pdo = getDatabaseConnection();

    $stmt = $pdo->prepare(
        'SELECT `backup_filename`, `backup_json`, `updated_at`
         FROM `app_backups`
         WHERE `id` = :id AND `backup_filename` = :filename
         LIMIT 1'
    );
    $stmt->execute([
        ':id'       => FIXED_BACKUP_ID,
        ':filename' => EXPECTED_BACKUP_FILENAME,
    ]);

    $row = $stmt->fetch();
    if ($row === false || empty($row['backup_json'])) {
        sendJsonResponse(404, [
            'success' => false,
            'code'    => 'NO_BACKUP',
            'message' => 'No backup available.',
        ]);
    }

    try {
        $backupData = json_decode((string) $row['backup_json'], true, 512, JSON_THROW_ON_ERROR);
    } catch (JsonException $e) {
        error_log('[MesserHisab] Stored backup_json is corrupted: ' . $e->getMessage());
        sendJsonResponse(500, [
            'success' => false,
            'code'    => 'INVALID_JSON',
            'message' => 'Invalid JSON.',
        ]);
    }

    $validationError = validateBackupStructure($backupData);
    if ($validationError !== null) {
        error_log('[MesserHisab] Stored backup schema invalid: ' . $validationError);
        sendJsonResponse(500, [
            'success' => false,
            'code'    => 'INVALID_JSON',
            'message' => 'Invalid JSON.',
        ]);
    }

    sendJsonResponse(200, [
        'success'   => true,
        'filename'  => (string) $row['backup_filename'],
        'updatedAt' => (string) ($row['updated_at'] ?? ''),
        'data'      => $backupData,
    ]);
} catch (PDOException $e) {
    error_log('[MesserHisab] get-backup.php database error: ' . $e->getMessage());
    sendJsonResponse(500, [
        'success' => false,
        'code'    => 'DB_CONNECTION_FAILED',
        'message' => 'Database connection failed.',
    ]);
} catch (Throwable $e) {
    error_log('[MesserHisab] get-backup.php unexpected error: ' . $e->getMessage());
    sendJsonResponse(500, [
        'success' => false,
        'code'    => 'PHP_API_ERROR',
        'message' => 'PHP API error.',
    ]);
}
