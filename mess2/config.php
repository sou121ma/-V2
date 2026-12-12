<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Server-Side Admin, Backup & Cache Configuration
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
// Fixed Backup & Cache Version Settings (Never user-controlled)
// ============================================================================

define('APP_DISPLAY_NAME', 'মেসের হিসাব V2');
define('BACKUP_FILE_NAME', 'MesserHisab_Backup.json');
define('BACKUP_DATA_DIR', __DIR__);
define('BACKUP_FILE_PATH', BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . BACKUP_FILE_NAME);
define('CACHE_VERSION_FILE', BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . 'cache-version.json');
define('ADMIN_CREDENTIALS_FILE', BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . '.admin_credentials.php');
define('API_TOKEN_FILE', BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . '.api_token.php');
define('MAX_BACKUP_UPLOAD_BYTES', 10 * 1024 * 1024); // 10 MB

// ============================================================================
// Shared HTTP No-Cache, Security, Session, CSRF & Validation Helpers
// ============================================================================

function sendNoCacheHeaders(): void
{
    header('Cache-Control: no-store, no-cache, must-revalidate, max-age=0');
    header('Pragma: no-cache');
    header('Expires: 0');
    header('Surrogate-Control: no-store');
    header('X-Content-Type-Options: nosniff');
}

function sendJsonResponse(int $statusCode, array $payload): void
{
    http_response_code($statusCode);
    header('Content-Type: application/json; charset=utf-8');
    sendNoCacheHeaders();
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

// ============================================================================
// Android App Programmatic Upload API Token Helpers (Protected dotfile)
// ============================================================================

function generateSecureApiToken(): string
{
    return bin2hex(random_bytes(24)); // 48-character cryptographically secure hex token
}

function isValidApiTokenFormat(string $token): bool
{
    return preg_match('/^[A-Za-z0-9_-]{32,128}$/', $token) === 1;
}

/**
 * Persists the API token configuration to the protected `.api_token.php` dotfile
 * using atomic file replacement and strict permissions.
 */
function saveApiTokenConfig(bool $enabled, string $token): bool
{
    $cleanToken = trim($token);
    if (!isValidApiTokenFormat($cleanToken)) {
        return false;
    }

    $updatedAt = date('d M Y, h:i:s A');
    $phpContent = "<?php\n"
        . "declare(strict_types=1);\n"
        . "if (isset(\$_SERVER['SCRIPT_FILENAME']) && realpath((string) \$_SERVER['SCRIPT_FILENAME']) === realpath(__FILE__)) {\n"
        . "    http_response_code(403);\n"
        . "    exit('Forbidden');\n"
        . "}\n"
        . "return [\n"
        . "    'enabled'   => " . ($enabled ? 'true' : 'false') . ",\n"
        . "    'token'     => " . var_export($cleanToken, true) . ",\n"
        . "    'updatedAt' => " . var_export($updatedAt, true) . ",\n"
        . "];\n";

    $tmpPath = BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . '.api_token_' . bin2hex(random_bytes(8)) . '.tmp';
    $written = @file_put_contents($tmpPath, $phpContent, LOCK_EX);
    if ($written === false) {
        @unlink($tmpPath);
        return false;
    }

    @chmod($tmpPath, 0600);
    if (!@rename($tmpPath, API_TOKEN_FILE)) {
        $fallback = @file_put_contents(API_TOKEN_FILE, $phpContent, LOCK_EX);
        @unlink($tmpPath);
        if ($fallback === false) {
            return false;
        }
        @chmod(API_TOKEN_FILE, 0600);
    }

    if (function_exists('opcache_invalidate')) {
        @opcache_invalidate(API_TOKEN_FILE, true);
    }
    clearstatcache(true, API_TOKEN_FILE);
    return true;
}

/**
 * Loads the server-side API token configuration.
 * When $autoCreateIfMissing is true (authenticated Admin Panel only), initializes a fresh
 * cryptographically random token (disabled by default until the admin enables & saves it).
 */
function getApiTokenConfig(bool $autoCreateIfMissing = false): array
{
    clearstatcache(true, API_TOKEN_FILE);
    if (is_file(API_TOKEN_FILE) && is_readable(API_TOKEN_FILE)) {
        if (function_exists('opcache_invalidate')) {
            @opcache_invalidate(API_TOKEN_FILE, true);
        }
        $loaded = @include API_TOKEN_FILE;
        if (
            is_array($loaded) &&
            isset($loaded['token']) &&
            is_string($loaded['token']) &&
            isValidApiTokenFormat($loaded['token'])
        ) {
            return [
                'enabled'   => !empty($loaded['enabled']),
                'token'     => $loaded['token'],
                'updatedAt' => (string) ($loaded['updatedAt'] ?? '-'),
                'persisted' => true,
            ];
        }
    }

    if ($autoCreateIfMissing) {
        $freshToken = generateSecureApiToken();
        $saved = saveApiTokenConfig(false, $freshToken);
        return [
            'enabled'   => false,
            'token'     => $freshToken,
            'updatedAt' => $saved ? date('d M Y, h:i:s A') : 'Not saved yet',
            'persisted' => $saved,
        ];
    }

    return [
        'enabled'   => false,
        'token'     => '',
        'updatedAt' => '-',
        'persisted' => false,
    ];
}

/**
 * Extracts an API upload token from `X-API-Token` or `Authorization: Bearer <token>` headers,
 * supporting Apache CGI/FastCGI environments as well as standard PHP setups.
 */
function extractRequestApiToken(): ?string
{
    $candidates = [];

    if (!empty($_SERVER['HTTP_X_API_TOKEN']) && is_string($_SERVER['HTTP_X_API_TOKEN'])) {
        $candidates[] = trim($_SERVER['HTTP_X_API_TOKEN']);
    }

    $authHeaders = [];
    if (!empty($_SERVER['HTTP_AUTHORIZATION']) && is_string($_SERVER['HTTP_AUTHORIZATION'])) {
        $authHeaders[] = $_SERVER['HTTP_AUTHORIZATION'];
    }
    if (!empty($_SERVER['REDIRECT_HTTP_AUTHORIZATION']) && is_string($_SERVER['REDIRECT_HTTP_AUTHORIZATION'])) {
        $authHeaders[] = $_SERVER['REDIRECT_HTTP_AUTHORIZATION'];
    }

    $rawHeaders = null;
    if (function_exists('getallheaders')) {
        $rawHeaders = @getallheaders();
    } elseif (function_exists('apache_request_headers')) {
        $rawHeaders = @apache_request_headers();
    }

    if (is_array($rawHeaders)) {
        foreach ($rawHeaders as $name => $value) {
            if (!is_string($name) || !is_string($value)) {
                continue;
            }
            $lower = strtolower(trim($name));
            if ($lower === 'x-api-token' && trim($value) !== '') {
                $candidates[] = trim($value);
            } elseif ($lower === 'authorization' && trim($value) !== '') {
                $authHeaders[] = $value;
            }
        }
    }

    foreach ($authHeaders as $auth) {
        if (preg_match('/^\s*Bearer\s+([^\s]+)\s*$/i', $auth, $m) === 1) {
            $candidates[] = trim($m[1]);
        }
    }

    foreach ($candidates as $tok) {
        if ($tok !== '') {
            return $tok;
        }
    }

    return null;
}

/**
 * Constant-time verification of a client-supplied API token against the enabled server token.
 */
function verifyApiToken(string $providedToken): bool
{
    $provided = trim($providedToken);
    if ($provided === '' || !isValidApiTokenFormat($provided)) {
        return false;
    }

    $cfg = getApiTokenConfig(false);
    if (empty($cfg['enabled']) || empty($cfg['token']) || !is_string($cfg['token'])) {
        return false;
    }

    return hash_equals($cfg['token'], $provided);
}

/**
 * Builds the full public URL to `admin/upload.php` from the current request safely.
 */
function buildCurrentUploadEndpointUrl(): string
{
    $scheme = isHttpsRequest() ? 'https' : 'http';
    $rawHost = (string) ($_SERVER['HTTP_HOST'] ?? 'localhost');
    $safeHost = preg_replace('/[^A-Za-z0-9.\-:]/', '', $rawHost);
    if ($safeHost === '' || $safeHost === null) {
        $safeHost = 'localhost';
    }
    $scriptName = (string) ($_SERVER['SCRIPT_NAME'] ?? '/admin/index.php');
    $dir = rtrim(str_replace('\\', '/', dirname($scriptName)), '/');
    return $scheme . '://' . $safeHost . $dir . '/upload.php';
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

/**
 * Returns the active cache-version metadata from cache-version.json (or falls back safely
 * to the backup file modification time if cache-version.json does not exist yet).
 */
function getCacheVersionInfo(): array
{
    clearstatcache(true, CACHE_VERSION_FILE);
    clearstatcache(true, BACKUP_FILE_PATH);

    if (is_file(CACHE_VERSION_FILE) && is_readable(CACHE_VERSION_FILE)) {
        $raw = @file_get_contents(CACHE_VERSION_FILE);
        if (is_string($raw) && trim($raw) !== '') {
            $parsed = json_decode($raw, true);
            if (is_array($parsed) && !empty($parsed['version'])) {
                return [
                    'version'       => (string) $parsed['version'],
                    'updatedAt'     => (string) ($parsed['updatedAt'] ?? '-'),
                    'updatedAtUnix' => (int) ($parsed['updatedAtUnix'] ?? 0),
                    'reason'        => (string) ($parsed['reason'] ?? 'initialized'),
                ];
            }
        }
    }

    $mtime = is_file(BACKUP_FILE_PATH) ? (int) @filemtime(BACKUP_FILE_PATH) : time();
    return [
        'version'       => (string) $mtime,
        'updatedAt'     => $mtime > 0 ? date('d M Y, h:i:s A', $mtime) : '-',
        'updatedAtUnix' => $mtime,
        'reason'        => 'default',
    ];
}

/**
 * Updates the website cache-version identifier atomically and cleans up any stray
 * temporary upload artifacts. NEVER deletes MesserHisab_Backup.json or site files.
 */
function bumpCacheVersion(string $reason = 'manual_clear'): array
{
    $nowUnix = time();
    $newInfo = [
        'version'       => $nowUnix . '-' . bin2hex(random_bytes(4)),
        'updatedAt'     => date('d M Y, h:i:s A', $nowUnix),
        'updatedAtUnix' => $nowUnix,
        'reason'        => $reason,
    ];

    $encoded = json_encode($newInfo, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_PRETTY_PRINT);
    $written = false;

    if (is_string($encoded) && is_dir(BACKUP_DATA_DIR) && is_writable(BACKUP_DATA_DIR)) {
        $tmpPath = BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . '.cache_ver_' . bin2hex(random_bytes(6)) . '.tmp';
        if (@file_put_contents($tmpPath, $encoded, LOCK_EX) !== false) {
            @chmod($tmpPath, 0644);
            if (@rename($tmpPath, CACHE_VERSION_FILE)) {
                $written = true;
            } else {
                $written = (@file_put_contents(CACHE_VERSION_FILE, $encoded, LOCK_EX) !== false);
                @chmod(CACHE_VERSION_FILE, 0644);
                @unlink($tmpPath);
            }
        } else {
            @unlink($tmpPath);
        }
    }

    // Safely clean ONLY leftover temporary upload files (never MesserHisab_Backup.json or site files)
    $removedTempCount = 0;
    $tempPattern = BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . '.' . BACKUP_FILE_NAME . '.tmp.*';
    $staleTemps = @glob($tempPattern);
    if (is_array($staleTemps)) {
        foreach ($staleTemps as $stalePath) {
            if (is_file($stalePath) && @unlink($stalePath)) {
                $removedTempCount++;
            }
        }
    }

    // Clear PHP file stat cache and invalidate OPcache for backup-data.php if enabled on host
    clearstatcache(true);
    if (function_exists('opcache_invalidate')) {
        $deliveryScript = BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . 'backup-data.php';
        if (is_file($deliveryScript)) {
            @opcache_invalidate($deliveryScript, true);
        }
    }

    $newInfo['persisted'] = $written;
    $newInfo['cleanedTempFiles'] = $removedTempCount;
    return $newInfo;
}

/**
 * Reads and validates MesserHisab_Backup.json directly from disk (bypassing stat cache).
 * Returns metadata summary array or null if missing/unreadable.
 */
function getCurrentBackupMetadata(): ?array
{
    clearstatcache(true, BACKUP_FILE_PATH);
    if (!is_file(BACKUP_FILE_PATH) || !is_readable(BACKUP_FILE_PATH)) {
        return null;
    }

    $size = @filesize(BACKUP_FILE_PATH);
    $mtime = @filemtime(BACKUP_FILE_PATH);
    $raw = @file_get_contents(BACKUP_FILE_PATH);
    if (!is_string($raw)) {
        return null;
    }

    if (strncmp($raw, "\xEF\xBB\xBF", 3) === 0) {
        $raw = substr($raw, 3);
    }

    $parsed = json_decode($raw, true);
    $isValid = is_array($parsed) && validateMesserHisabBackup($parsed) === null;

    return [
        'exists'        => true,
        'valid'         => $isValid,
        'filename'      => BACKUP_FILE_NAME,
        'sizeBytes'     => is_int($size) ? $size : 0,
        'updatedAt'     => is_int($mtime) ? date('d M Y, h:i A', $mtime) : '-',
        'updatedAtUnix' => is_int($mtime) ? $mtime : 0,
        'schemaVersion' => is_array($parsed) ? (int) ($parsed['schemaVersion'] ?? 1) : 0,
        'members'       => is_array($parsed['teamMembers'] ?? null) ? count($parsed['teamMembers']) : 0,
        'periods'       => is_array($parsed['mealPeriods'] ?? null) ? count($parsed['mealPeriods']) : 0,
        'expenses'      => is_array($parsed['marketExpenses'] ?? null) ? count($parsed['marketExpenses']) : 0,
        'meals'         => is_array($parsed['mealEntries'] ?? null) ? count($parsed['mealEntries']) : 0,
    ];
}
