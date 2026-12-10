<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Read-Only Backup Retrieval Endpoint
 * Endpoint: GET get-backup.php
 *
 * Connects independently to the shared Aiven MySQL database over TLS using PDO,
 * retrieves the single active JSON backup (`MesserHisab_Backup.json`), validates it,
 * and returns clean JSON without ever exposing database credentials or raw errors.
 */

ini_set('display_errors', '0');
ini_set('display_startup_errors', '0');
ini_set('log_errors', '1');
error_reporting(E_ALL);

const FIXED_BACKUP_ID = 1;
const EXPECTED_BACKUP_FILENAME = 'MesserHisab_Backup.json';

function sendJsonResponse(int $statusCode, array $payload): void
{
    http_response_code($statusCode);
    header('Content-Type: application/json; charset=utf-8');
    header('Cache-Control: no-store, no-cache, must-revalidate, max-age=0');
    header('Pragma: no-cache');
    header('X-Content-Type-Options: nosniff');
    echo json_encode($payload, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}

function validateBackupStructure(mixed $backup): ?string
{
    if (!is_array($backup)) {
        return 'Backup JSON root must be an object.';
    }
    if (($backup['app'] ?? null) !== 'MesserHisab') {
        return 'Invalid backup signature.';
    }
    $requiredArrays = [
        'teamMembers',
        'mealPeriods',
        'marketExpenses',
        'mealEntries',
        'mealParticipants',
    ];
    foreach ($requiredArrays as $field) {
        if (!array_key_exists($field, $backup) || !is_array($backup[$field])) {
            return 'Backup JSON missing required section: ' . $field;
        }
    }
    return null;
}

if (strtoupper((string) ($_SERVER['REQUEST_METHOD'] ?? '')) !== 'GET') {
    header('Allow: GET');
    sendJsonResponse(405, [
        'success' => false,
        'code'    => 'METHOD_NOT_ALLOWED',
        'message' => 'Only GET requests are allowed.',
    ]);
}

require_once __DIR__ . '/config.php';

$host = trim((string) ($db_host ?? ''));
$port = trim((string) ($db_port ?? ''));
$name = trim((string) ($db_name ?? ''));
$user = trim((string) ($db_user ?? ''));
$pass = (string) ($db_pass ?? '');

if (
    $host === '' || $host === 'YOUR_AIVEN_HOST' ||
    $port === '' || $port === 'YOUR_AIVEN_PORT' ||
    $name === '' || $name === 'YOUR_DATABASE_NAME' ||
    $user === '' || $user === 'YOUR_USERNAME' ||
    $pass === '' || $pass === 'YOUR_PASSWORD'
) {
    error_log('[MesserHisab] config.php still has placeholder or empty Aiven MySQL credentials.');
    sendJsonResponse(503, [
        'success' => false,
        'code'    => 'DB_CONNECTION_FAILED',
        'message' => 'Database connection failed.',
    ]);
}

try {
    $dsn = sprintf(
        'mysql:host=%s;port=%s;dbname=%s;charset=utf8mb4',
        $host,
        $port,
        $name
    );

    $pdoOptions = [
        PDO::ATTR_ERRMODE            => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        PDO::ATTR_EMULATE_PREPARES   => false,
        PDO::ATTR_TIMEOUT            => 10,
    ];

    // Configure TLS for Aiven MySQL:
    // 1. If Aiven's ca.pem is placed beside config.php, enable strict CA certificate verification.
    // 2. Otherwise, enforce TLS encryption automatically via mysqlnd SSL options.
    $caCertPath = __DIR__ . '/ca.pem';
    if (is_file($caCertPath) && is_readable($caCertPath)) {
        $resolvedCa = realpath($caCertPath);
        if ($resolvedCa !== false) {
            $pdoOptions[PDO::MYSQL_ATTR_SSL_CA] = $resolvedCa;
            $pdoOptions[PDO::MYSQL_ATTR_SSL_VERIFY_SERVER_CERT] = true;
        }
    } else {
        $pdoOptions[PDO::MYSQL_ATTR_SSL_CIPHER] = 'DEFAULT';
        $pdoOptions[PDO::MYSQL_ATTR_SSL_VERIFY_SERVER_CERT] = false;
    }

    $pdo = new PDO($dsn, $user, $pass, $pdoOptions);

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
        error_log('[MesserHisab] Stored backup JSON decode error: ' . $e->getMessage());
        sendJsonResponse(500, [
            'success' => false,
            'code'    => 'INVALID_JSON',
            'message' => 'Invalid JSON.',
        ]);
    }

    $validationError = validateBackupStructure($backupData);
    if ($validationError !== null) {
        error_log('[MesserHisab] Stored backup JSON schema error: ' . $validationError);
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
    // Log detailed reason server-side only; never expose DB host/user/password/SQL errors to visitors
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
