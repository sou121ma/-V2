<?php
declare(strict_types=1);

/**
 * মেসের হিসাব (Messer Hisab) — Database & Server Connection Test API
 * Endpoint: GET / POST php/test-connection.php
 *
 * Verifies API token authentication and confirms PHP can connect to MySQL
 * without exposing any database credentials or internal error details.
 */

require_once __DIR__ . '/config.php';

$method = strtoupper((string) ($_SERVER['REQUEST_METHOD'] ?? ''));
if ($method !== 'GET' && $method !== 'POST') {
    header('Allow: GET, POST');
    sendJsonResponse(405, [
        'success' => false,
        'code'    => 'METHOD_NOT_ALLOWED',
        'message' => 'Only GET or POST requests are allowed.',
    ]);
}

enforceHttpsIfRequired();
requireValidApiToken();

try {
    $pdo = getDatabaseConnection();
    $pdo->query('SELECT 1');

    $tableCheck = $pdo->prepare("SHOW TABLES LIKE 'app_backups'");
    $tableCheck->execute();
    $tableExists = $tableCheck->fetch() !== false;

    if (!$tableExists) {
        sendJsonResponse(500, [
            'success'    => false,
            'code'       => 'SCHEMA_MISSING',
            'tableReady' => false,
            'message'    => 'Connected to MySQL, but table "app_backups" is missing. Import database.sql first.',
        ]);
    }

    sendJsonResponse(200, [
        'success'    => true,
        'tableReady' => true,
        'filename'   => EXPECTED_BACKUP_FILENAME,
        'message'    => 'Database connection successful.',
    ]);
} catch (PDOException $e) {
    error_log('[MesserHisab] test-connection.php database error: ' . $e->getMessage());
    sendJsonResponse(500, [
        'success' => false,
        'code'    => 'DB_CONNECTION_FAILED',
        'message' => 'Database connection failed.',
    ]);
} catch (Throwable $e) {
    error_log('[MesserHisab] test-connection.php unexpected error: ' . $e->getMessage());
    sendJsonResponse(500, [
        'success' => false,
        'code'    => 'PHP_API_ERROR',
        'message' => 'PHP API error.',
    ]);
}
