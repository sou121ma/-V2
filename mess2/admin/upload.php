<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Protected Admin JSON Backup Upload Handler
 * Endpoint: POST /mess2/admin/upload.php
 *
 * Security & Replacement Guarantees:
 * - Authenticates via EITHER:
 *     (A) Enabled API Token (`X-API-Token: <token>` or `Authorization: Bearer <token>`) for Android App direct upload, OR
 *     (B) Authenticated PHP admin browser session + valid CSRF token.
 * - Rejects non-JSON extensions, dangerous double extensions, PHP/HTML MIME types, and PHP tags.
 * - Enforces maximum upload size (10 MB) and validates complete MesserHisab JSON structure.
 * - Always saves to the single fixed path `MesserHisab_Backup.json` (never user-controlled,
 *   never creates duplicate backup files or timestamped copies).
 * - Uses temporary file + atomic rename() so failed/incomplete uploads never corrupt the existing backup.
 */

require_once dirname(__DIR__) . '/config.php';

function sendUploadJson(int $statusCode, array $payload): void
{
    http_response_code($statusCode);
    header('Content-Type: application/json; charset=utf-8');
    header('Cache-Control: no-store, no-cache, must-revalidate, max-age=0');
    header('Pragma: no-cache');
    header('X-Content-Type-Options: nosniff');
    echo json_encode($payload, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}

if (strtoupper((string) ($_SERVER['REQUEST_METHOD'] ?? '')) !== 'POST') {
    header('Allow: POST');
    sendUploadJson(405, [
        'success' => false,
        'message' => 'Only POST requests are allowed.',
    ]);
}

$authenticatedVia = null;
$providedApiToken = extractRequestApiToken();

if ($providedApiToken !== null) {
    if (!verifyApiToken($providedApiToken)) {
        usleep(300000); // Slow down token guessing attempts
        sendUploadJson(401, [
            'success' => false,
            'code'    => 'INVALID_API_TOKEN',
            'message' => 'Invalid or disabled API token. Enable Programmatic Upload and verify your token in Admin Panel.',
        ]);
    }
    $authenticatedVia = 'api_token';
} else {
    startSecureSession();

    if (!isAdminAuthenticated()) {
        sendUploadJson(401, [
            'success' => false,
            'message' => 'Session expired or unauthorized. Please log in again or provide a valid API Token.',
        ]);
    }

    $submittedCsrf = isset($_POST['csrf_token'])
        ? (string) $_POST['csrf_token']
        : (string) ($_SERVER['HTTP_X_CSRF_TOKEN'] ?? '');

    if (!verifyCsrfToken($submittedCsrf)) {
        sendUploadJson(403, [
            'success' => false,
            'message' => 'Security verification failed (invalid CSRF token). Refresh the page and try again.',
        ]);
    }
    $authenticatedVia = 'admin_session';
}

if (!isset($_FILES['backup_file']) || !is_array($_FILES['backup_file'])) {
    sendUploadJson(400, [
        'success' => false,
        'message' => 'No JSON backup file was uploaded. Please select a .json file.',
    ]);
}

$file = $_FILES['backup_file'];
$uploadError = (int) ($file['error'] ?? UPLOAD_ERR_NO_FILE);

if ($uploadError !== UPLOAD_ERR_OK) {
    $errorMessages = [
        UPLOAD_ERR_INI_SIZE   => 'File exceeds the server maximum upload size limit.',
        UPLOAD_ERR_FORM_SIZE  => 'File exceeds the maximum allowed upload size (10 MB).',
        UPLOAD_ERR_PARTIAL    => 'The file was only partially uploaded. Please try again.',
        UPLOAD_ERR_NO_FILE    => 'Please choose a JSON backup file before uploading.',
        UPLOAD_ERR_NO_TMP_DIR => 'Server temporary upload folder is missing on this host.',
        UPLOAD_ERR_CANT_WRITE => 'Server failed to write uploaded file to temporary storage.',
        UPLOAD_ERR_EXTENSION  => 'A server PHP extension blocked the file upload.',
    ];
    sendUploadJson(400, [
        'success' => false,
        'message' => $errorMessages[$uploadError] ?? 'File upload failed due to a server upload error.',
    ]);
}

$tmpUploadedPath = (string) ($file['tmp_name'] ?? '');
if ($tmpUploadedPath === '' || !is_uploaded_file($tmpUploadedPath)) {
    sendUploadJson(400, [
        'success' => false,
        'message' => 'Invalid file upload source.',
    ]);
}

$originalName = basename((string) ($file['name'] ?? ''));
if ($originalName === '') {
    sendUploadJson(400, [
        'success' => false,
        'message' => 'Uploaded filename is missing.',
    ]);
}

// Strict extension check: must end in .json and never contain executable/script extensions
$lowerName = strtolower($originalName);
if (strlen($lowerName) < 6 || substr($lowerName, -5) !== '.json') {
    sendUploadJson(400, [
        'success' => false,
        'message' => 'Invalid file type. Only .json backup files are allowed.',
    ]);
}

if (preg_match('/\.(php\d*|phtml|phar|htaccess|js|html?|exe|sh|cgi|pl|py|jsp|asp|aspx)(\.|$)/i', $lowerName) === 1) {
    sendUploadJson(400, [
        'success' => false,
        'message' => 'Rejected filename: executable or script extensions are not permitted.',
    ]);
}

$fileSize = (int) ($file['size'] ?? 0);
if ($fileSize <= 0) {
    sendUploadJson(400, [
        'success' => false,
        'message' => 'The selected JSON file is empty.',
    ]);
}

if ($fileSize > MAX_BACKUP_UPLOAD_BYTES) {
    sendUploadJson(413, [
        'success' => false,
        'message' => 'File is too large. Maximum allowed size is 10 MB.',
    ]);
}

// MIME type check when PHP fileinfo extension is enabled on the host
if (function_exists('finfo_open')) {
    $finfo = @finfo_open(FILEINFO_MIME_TYPE);
    if ($finfo !== false) {
        $detectedMime = strtolower((string) @finfo_file($finfo, $tmpUploadedPath));
        @finfo_close($finfo);
        $allowedMimes = [
            'application/json',
            'text/json',
            'text/plain',
            'application/octet-stream',
            'inode/x-empty',
        ];
        if ($detectedMime !== '' && !in_array($detectedMime, $allowedMimes, true)) {
            sendUploadJson(400, [
                'success' => false,
                'message' => 'Invalid file content type. Please upload a valid JSON backup file.',
            ]);
        }
    }
}

$rawContent = @file_get_contents($tmpUploadedPath);
if ($rawContent === false || trim($rawContent) === '') {
    sendUploadJson(400, [
        'success' => false,
        'message' => 'Uploaded JSON file is empty or could not be read.',
    ]);
}

// Strip optional UTF-8 BOM if present
if (strncmp($rawContent, "\xEF\xBB\xBF", 3) === 0) {
    $rawContent = substr($rawContent, 3);
}

// Defense-in-depth: block PHP open tags or HTML script tags masquerading as JSON
$trimmedStart = ltrim($rawContent);
if (
    stripos($trimmedStart, '<?php') === 0 ||
    stripos($trimmedStart, '<?=') === 0 ||
    stripos($trimmedStart, '<script') === 0
) {
    sendUploadJson(400, [
        'success' => false,
        'message' => 'Invalid JSON file content.',
    ]);
}

try {
    $decoded = json_decode($rawContent, true, 512, JSON_THROW_ON_ERROR);
} catch (JsonException $e) {
    sendUploadJson(400, [
        'success' => false,
        'message' => 'Invalid JSON document. Please upload a valid backup exported from মেসের হিসাব V2.',
    ]);
}

$schemaError = validateMesserHisabBackup($decoded);
if ($schemaError !== null) {
    sendUploadJson(400, [
        'success' => false,
        'message' => $schemaError,
    ]);
}

// Re-encode clean canonical UTF-8 JSON so only pure validated JSON is ever written to disk
try {
    $cleanJson = json_encode(
        $decoded,
        JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_PRETTY_PRINT | JSON_THROW_ON_ERROR
    );
} catch (JsonException $e) {
    sendUploadJson(500, [
        'success' => false,
        'message' => 'Could not encode validated JSON backup.',
    ]);
}

// Confirm target directory is writable before attempting replacement
if (!is_dir(BACKUP_DATA_DIR) || !is_writable(BACKUP_DATA_DIR)) {
    sendUploadJson(500, [
        'success' => false,
        'message' => 'Website folder is not writable by PHP. Please set folder write permissions (e.g. 755) on your hosting panel.',
    ]);
}

// Atomic replacement via temporary file in the same directory so previous valid backup is preserved on any error
$tempFilePath = BACKUP_DATA_DIR . DIRECTORY_SEPARATOR . '.' . BACKUP_FILE_NAME . '.tmp.' . bin2hex(random_bytes(8));

try {
    $handle = @fopen($tempFilePath, 'wb');
    if ($handle === false) {
        throw new RuntimeException('Unable to create temporary upload file.');
    }

    $expectedBytes = strlen($cleanJson);
    $writtenBytes = 0;

    if (@flock($handle, LOCK_EX)) {
        $writtenBytes = (int) @fwrite($handle, $cleanJson);
        @fflush($handle);
        @flock($handle, LOCK_UN);
    } else {
        $writtenBytes = (int) @fwrite($handle, $cleanJson);
        @fflush($handle);
    }
    @fclose($handle);

    if ($writtenBytes !== $expectedBytes) {
        throw new RuntimeException('Incomplete write while saving backup file.');
    }

    @chmod($tempFilePath, 0644);

    // Replace existing MesserHisab_Backup.json atomically (never creates multiple backup files)
    if (!@rename($tempFilePath, BACKUP_FILE_PATH)) {
        // Fallback for rare hosting filesystems where rename over existing file is restricted
        $fallbackBytes = @file_put_contents(BACKUP_FILE_PATH, $cleanJson, LOCK_EX);
        if ($fallbackBytes !== $expectedBytes) {
            throw new RuntimeException('Could not replace existing MesserHisab_Backup.json.');
        }
        @chmod(BACKUP_FILE_PATH, 0644);
        @unlink($tempFilePath);
    }
} catch (Throwable $e) {
    if (is_file($tempFilePath)) {
        @unlink($tempFilePath);
    }
    error_log('[MesserHisab Admin Upload] ' . $e->getMessage());
    sendUploadJson(500, [
        'success' => false,
        'message' => 'Failed to save backup file. Your previous backup has been preserved.',
    ]);
}

// Automatically invalidate website cache version so all visitors fetch the newly uploaded backup
$cacheInfo = bumpCacheVersion('backup_upload');
$backupMeta = getCurrentBackupMetadata();

sendUploadJson(200, [
    'success'     => true,
    'authMode'    => $authenticatedVia,
    'titleBn'     => 'ব্যাকআপ সফলভাবে আপডেট হয়েছে!',
    'subtitleBn'  => 'আপনার Website-এর তথ্য এখন সর্বশেষ Backup অনুযায়ী আপডেট হয়েছে।',
    'filename'    => BACKUP_FILE_NAME,
    'sizeBytes'   => $backupMeta['sizeBytes'] ?? strlen($cleanJson),
    'updatedAt'   => $backupMeta['updatedAt'] ?? date('d M Y, h:i A'),
    'redirectUrl' => '../',
    'cacheInfo'   => $cacheInfo,
    'backupInfo'  => $backupMeta,
    'summary'     => [
        'members'  => count($decoded['teamMembers']),
        'periods'  => count($decoded['mealPeriods']),
        'expenses' => count($decoded['marketExpenses']),
        'meals'    => count($decoded['mealEntries']),
    ],
]);
