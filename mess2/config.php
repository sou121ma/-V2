<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Server-Side Admin & Backup Configuration
 *
 * No MySQL, no external database, and no third-party dependencies required.
 * This file is protected from direct public HTTP access by .htaccess and the guard below.
 *
 * HOW TO CONFIGURE ADMIN LOGIN:
 * Option A (Automatic First-Run Setup — Easiest on Free PHP Hosting):
 *   Leave $ADMIN_PASSWORD_HASH empty below, upload the site, and visit /mess2/admin
 *   once to set your admin username and password through the browser.
 *
 * Option B (Manual Config):
 *   Generate a bcrypt hash with PHP:
 *     php -r "echo password_hash('YourStrongPassword', PASSWORD_DEFAULT);"
 *   and paste it into $ADMIN_PASSWORD_HASH below. A configured hash in config.php
 *   always overrides any first-run credential file.
 */

if (
    isset($_SERVER['SCRIPT_FILENAME']) &&
    realpath((string) $_SERVER['SCRIPT_FILENAME']) === realpath(__FILE__)
) {
    http_response_code(403);
    header('Content-Type: text/plain; charset=utf-8');
    exit('403 Forbidden');
}

ini_set('display_errors', '0');
ini_set('display_startup_errors', '0');
ini_set('log_errors', '1');
error_reporting(E_ALL);

// ============================================================================
// Admin Authentication Settings (No plain-text passwords!)
// ============================================================================

$ADMIN_USERNAME = 'admin';
$ADMIN_PASSWORD_HASH = ''; // Optional: paste password_hash('your_password', PASSWORD_DEFAULT) here

// ============================================================================
// Fixed Backup File Settings (Never user-controlled)
// ============================================================================

define('APP_DISPLAY_NAME', 'মেসের হিসাব V2');
define('BACKUP_FILE_NAME', 'MesserHisab_Backup.json');
define('BACKUP_DATA_DIR', __DIR__);
define('BACKUP_FILE_PATH', BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . BACKUP_FILE_NAME);
define('ADMIN_CREDENTIALS_FILE', BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . '.admin_credentials.php');
define('MAX_BACKUP_UPLOAD_BYTES', 10 * 1024 * 1024); // 10 MB

// ============================================================================
// Shared Security, Session, CSRF & Validation Helpers
// ============================================================================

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

function startSecureSession(): void
{
    if (session_status() === PHP_SESSION_ACTIVE) {
        return;
    }

    ini_set('session.use_only_cookies', '1');
    ini_set('session.use_strict_mode', '1');
    ini_set('session.cookie_httponly', '1');

    session_name('MESSER_ADMIN_SESSID');
    session_set_cookie_params([
        'lifetime' => 0,
        'path'     => '/',
        'secure'   => isHttpsRequest(),
        'httponly' => true,
        'samesite' => 'Lax',
    ]);

    session_start();
}

function getCsrfToken(): string
{
    startSecureSession();
    if (empty($_SESSION['csrf_token']) || !is_string($_SESSION['csrf_token'])) {
        $_SESSION['csrf_token'] = bin2hex(random_bytes(32));
    }
    return $_SESSION['csrf_token'];
}

function verifyCsrfToken(?string $token): bool
{
    startSecureSession();
    if (!is_string($token) || $token === '' || empty($_SESSION['csrf_token'])) {
        return false;
    }
    return hash_equals((string) $_SESSION['csrf_token'], $token);
}

/**
 * Returns active admin credentials ['username' => ..., 'password_hash' => ...]
 * or null if neither config.php nor first-run setup has configured a password hash yet.
 */
function getActiveAdminCredentials(): ?array
{
    global $ADMIN_USERNAME, $ADMIN_PASSWORD_HASH;

    $cfgHash = trim((string) $ADMIN_PASSWORD_HASH);
    $cfgUser = trim((string) $ADMIN_USERNAME) ?: 'admin';
    if ($cfgHash !== '') {
        return [
            'username'      => $cfgUser,
            'password_hash' => $cfgHash,
            'source'        => 'config',
        ];
    }

    if (is_file(ADMIN_CREDENTIALS_FILE) && is_readable(ADMIN_CREDENTIALS_FILE)) {
        $loaded = @include ADMIN_CREDENTIALS_FILE;
        if (
            is_array($loaded) &&
            !empty($loaded['username']) &&
            !empty($loaded['password_hash']) &&
            is_string($loaded['username']) &&
            is_string($loaded['password_hash'])
        ) {
            return [
                'username'      => $loaded['username'],
                'password_hash' => $loaded['password_hash'],
                'source'        => 'setup',
            ];
        }
    }

    return null;
}

/**
 * Saves initial admin credentials (hashed with password_hash) during one-time first-run setup.
 * Refuses to overwrite if credentials are already configured.
 */
function saveFirstRunAdminCredentials(string $username, string $plainPassword): bool
{
    if (getActiveAdminCredentials() !== null) {
        return false;
    }

    $cleanUser = trim($username);
    if ($cleanUser === '' || strlen($cleanUser) > 64 || strlen($plainPassword) < 8) {
        return false;
    }

    $hash = password_hash($plainPassword, PASSWORD_DEFAULT);
    if ($hash === false) {
        return false;
    }

    $phpContent = "<?php\n"
        . "declare(strict_types=1);\n"
        . "if (isset(\$_SERVER['SCRIPT_FILENAME']) && realpath((string) \$_SERVER['SCRIPT_FILENAME']) === realpath(__FILE__)) {\n"
        . "    http_response_code(403);\n"
        . "    exit('Forbidden');\n"
        . "}\n"
        . "return [\n"
        . "    'username'      => " . var_export($cleanUser, true) . ",\n"
        . "    'password_hash' => " . var_export($hash, true) . ",\n"
        . "];\n";

    $tmpPath = BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . '.admin_cred_' . bin2hex(random_bytes(8)) . '.tmp';
    $written = @file_put_contents($tmpPath, $phpContent, LOCK_EX);
    if ($written === false) {
        @unlink($tmpPath);
        return false;
    }

    @chmod($tmpPath, 0600);
    if (!@rename($tmpPath, ADMIN_CREDENTIALS_FILE)) {
        $fallback = @file_put_contents(ADMIN_CREDENTIALS_FILE, $phpContent, LOCK_EX);
        @unlink($tmpPath);
        if ($fallback === false) {
            return false;
        }
        @chmod(ADMIN_CREDENTIALS_FILE, 0600);
    }

    return true;
}

function isAdminAuthenticated(): bool
{
    startSecureSession();
    return !empty($_SESSION['admin_logged_in']) &&
        $_SESSION['admin_logged_in'] === true &&
        !empty($_SESSION['admin_username']);
}

/**
 * Validates that decoded JSON matches the MesserHisab Android backup structure.
 * Returns null if valid, or a clear error message if invalid.
 */
function validateMesserHisabBackup($decoded): ?string
{
    if (!is_array($decoded) || ($decoded !== [] && array_keys($decoded) === range(0, count($decoded) - 1))) {
        return 'Invalid JSON format: backup root must be a JSON object.';
    }

    if (($decoded['app'] ?? null) !== 'MesserHisab') {
        return 'Invalid backup file: expected "app": "MesserHisab" from মেসের হিসাব app.';
    }

    $requiredArrays = [
        'teamMembers',
        'mealPeriods',
        'marketExpenses',
        'mealEntries',
        'mealParticipants',
    ];

    foreach ($requiredArrays as $field) {
        if (!array_key_exists($field, $decoded) || !is_array($decoded[$field])) {
            return sprintf('Invalid backup structure: missing "%s" list.', $field);
        }
    }

    return null;
}

function getCurrentBackupMetadata(): ?array
{
    if (!is_file(BACKUP_FILE_PATH) || !is_readable(BACKUP_FILE_PATH)) {
        return null;
    }

    $size = @filesize(BACKUP_FILE_PATH);
    $mtime = @filemtime(BACKUP_FILE_PATH);
    $raw = @file_get_contents(BACKUP_FILE_PATH);
    $parsed = is_string($raw) ? json_decode($raw, true) : null;

    return [
        'exists'    => true,
        'filename'  => BACKUP_FILE_NAME,
        'sizeBytes' => is_int($size) ? $size : 0,
        'updatedAt' => is_int($mtime) ? date('d M Y, h:i A', $mtime) : '-',
        'members'   => is_array($parsed['teamMembers'] ?? null) ? count($parsed['teamMembers']) : 0,
        'periods'   => is_array($parsed['mealPeriods'] ?? null) ? count($parsed['mealPeriods']) : 0,
        'expenses'  => is_array($parsed['marketExpenses'] ?? null) ? count($parsed['marketExpenses']) : 0,
        'meals'     => is_array($parsed['mealEntries'] ?? null) ? count($parsed['mealEntries']) : 0,
    ];
}
