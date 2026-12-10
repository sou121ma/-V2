<?php
declare(strict_types=1);

/**
 * মেসের হিসাব (Messer Hisab) — Server-Side Configuration & Shared Helpers
 *
 * SECURITY:
 * - Never expose this file publicly (.htaccess denies direct HTTP access).
 * - Update the database credentials and API_UPLOAD_TOKEN below (or set Apache
 *   SetEnv / environment variables) before deploying to production.
 */

// Block direct HTTP execution of config.php
if (
    isset($_SERVER['SCRIPT_FILENAME']) &&
    realpath((string) $_SERVER['SCRIPT_FILENAME']) === realpath(__FILE__)
) {
    http_response_code(403);
    header('Content-Type: application/json; charset=utf-8');
    echo json_encode([
        'success' => false,
        'code'    => 'FORBIDDEN',
        'message' => 'Direct access is forbidden.',
    ]);
    exit;
}

// Production error handling: log errors on server, never display raw errors to visitors
ini_set('display_errors', '0');
ini_set('display_startup_errors', '0');
ini_set('log_errors', '1');
error_reporting(E_ALL);

// ============================================================================
// Server-Side Configuration (Override via Environment Variables or Edit Here)
// ============================================================================

define('DB_HOST', getenv('MESS_DB_HOST') ?: '127.0.0.1');
define('DB_PORT', getenv('MESS_DB_PORT') ?: '3306');
define('DB_NAME', getenv('MESS_DB_NAME') ?: 'messer_hisab');
define('DB_USER', getenv('MESS_DB_USER') ?: 'your_mysql_username');
define('DB_PASS', getenv('MESS_DB_PASS') ?: 'your_mysql_password');

// Shared secret token required by upload.php & test-connection.php.
// Generate a strong random token (32+ chars), set it here, and enter the same
// token in the Android app's Server Configuration screen.
define('API_UPLOAD_TOKEN', getenv('MESS_API_TOKEN') ?: 'CHANGE_ME_TO_A_STRONG_RANDOM_TOKEN');

// Fixed single backup record settings (no duplicate records are ever created)
define('FIXED_BACKUP_ID', 1);
define('EXPECTED_BACKUP_FILENAME', 'MesserHisab_Backup.json');

// Maximum allowed JSON upload size (10 MB)
define('MAX_UPLOAD_BYTES', 10 * 1024 * 1024);

// Set to true on production HTTPS hosting to reject plain HTTP upload/test calls
define('REQUIRE_HTTPS_FOR_API', filter_var(getenv('MESS_REQUIRE_HTTPS') ?: 'false', FILTER_VALIDATE_BOOLEAN));

// ============================================================================
// Shared Security & Response Helpers
// ============================================================================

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

function isHttpsRequest(): bool
{
    if (!empty($_SERVER['HTTPS']) && strtolower((string) $_SERVER['HTTPS']) !== 'off') {
        return true;
    }
    if (isset($_SERVER['SERVER_PORT']) && (int) $_SERVER['SERVER_PORT'] === 443) {
        return true;
    }
    if (!empty($_SERVER['HTTP_X_FORWARDED_PROTO']) && strtolower((string) $_SERVER['HTTP_X_FORWARDED_PROTO']) === 'https') {
        return true;
    }
    return false;
}

function enforceHttpsIfRequired(): void
{
    if (REQUIRE_HTTPS_FOR_API && !isHttpsRequest()) {
        sendJsonResponse(403, [
            'success' => false,
            'code'    => 'HTTPS_REQUIRED',
            'message' => 'HTTPS is required for this endpoint.',
        ]);
    }
}

function getRequestApiToken(): string
{
    $authHeader = '';
    if (!empty($_SERVER['HTTP_AUTHORIZATION'])) {
        $authHeader = (string) $_SERVER['HTTP_AUTHORIZATION'];
    } elseif (!empty($_SERVER['REDIRECT_HTTP_AUTHORIZATION'])) {
        $authHeader = (string) $_SERVER['REDIRECT_HTTP_AUTHORIZATION'];
    } elseif (function_exists('getallheaders')) {
        $headers = getallheaders();
        if (is_array($headers)) {
            foreach ($headers as $key => $val) {
                if (strcasecmp((string) $key, 'Authorization') === 0) {
                    $authHeader = (string) $val;
                    break;
                }
            }
        }
    }

    if (preg_match('/^\s*Bearer\s+(.+)\s*$/i', $authHeader, $matches) === 1) {
        return trim($matches[1]);
    }

    if (!empty($_SERVER['HTTP_X_API_TOKEN'])) {
        return trim((string) $_SERVER['HTTP_X_API_TOKEN']);
    }

    return '';
}

function requireValidApiToken(): void
{
    $configured = trim((string) API_UPLOAD_TOKEN);
    if ($configured === '' || $configured === 'CHANGE_ME_TO_A_STRONG_RANDOM_TOKEN') {
        error_log('[MesserHisab] API_UPLOAD_TOKEN is not configured in php/config.php.');
        sendJsonResponse(503, [
            'success' => false,
            'code'    => 'SERVER_NOT_CONFIGURED',
            'message' => 'Server API token is not configured. Update php/config.php first.',
        ]);
    }

    $provided = getRequestApiToken();
    if ($provided === '' || !hash_equals($configured, $provided)) {
        sendJsonResponse(401, [
            'success' => false,
            'code'    => 'UNAUTHORIZED',
            'message' => 'Unauthorized request. Invalid or missing API token.',
        ]);
    }
}

/**
 * Establishes a hardened PDO connection to MySQL / MariaDB using server-side credentials.
 *
 * @throws PDOException
 */
function getDatabaseConnection(): PDO
{
    $dsn = sprintf(
        'mysql:host=%s;port=%s;dbname=%s;charset=utf8mb4',
        DB_HOST,
        DB_PORT,
        DB_NAME
    );

    return new PDO($dsn, DB_USER, DB_PASS, [
        PDO::ATTR_ERRMODE            => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        PDO::ATTR_EMULATE_PREPARES   => false,
        PDO::ATTR_TIMEOUT            => 10,
    ]);
}

/**
 * Validates the decoded MesserHisab JSON backup object.
 * Returns null if valid, or a short safe error string if invalid.
 */
function validateBackupStructure(mixed $backup): ?string
{
    if (!is_array($backup)) {
        return 'Backup JSON root must be a JSON object.';
    }

    if (($backup['app'] ?? null) !== 'MesserHisab') {
        return 'Invalid backup signature: expected app = "MesserHisab".';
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
            return sprintf('Invalid backup JSON: missing required array "%s".', $field);
        }
    }

    return null;
}
