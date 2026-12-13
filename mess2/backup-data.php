<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Database-Free Read-Only JSON Delivery Endpoint
 * Endpoint: GET /mess2/backup-data.php
 *
 * Delivers the latest `MesserHisab_Backup.json` straight from disk with strict
 * PHP Cache-Control headers so browsers and free-hosting caches never serve
 * stale JSON responses. Requires zero database connections.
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

$cacheInfo = getCacheVersionInfo();
$dataSourceConfig = getDataSourceConfig();
$activeMode = ($dataSourceConfig['mode'] ?? 'static') === 'live' ? 'live' : 'static';
$apiDataEndpoint = (string) ($dataSourceConfig['apiDataEndpoint'] ?? DEFAULT_API_DATA_ENDPOINT);

header('X-Cache-Version: ' . $cacheInfo['version']);
header('X-Data-Source: ' . $activeMode);

// In Live Data mode, return the configured API_DATA_ENDPOINT for browser-side api-data.js fetch
if ($activeMode === 'live') {
    sendJsonResponse(200, [
        'success'         => true,
        'dataSource'      => 'live',
        'apiDataEndpoint' => $apiDataEndpoint,
        'cacheVersion'    => $cacheInfo['version'],
        'cacheUpdatedAt'  => $cacheInfo['updatedAt'],
        'configUpdatedAt' => $dataSourceConfig['updatedAt'] ?? '-',
    ]);
}

clearstatcache(true, BACKUP_FILE_PATH);

if (!is_file(BACKUP_FILE_PATH)) {
    sendJsonResponse(404, [
        'success'         => false,
        'code'            => 'FILE_NOT_FOUND',
        'dataSource'      => 'static',
        'apiDataEndpoint' => $apiDataEndpoint,
        'cacheVersion'    => $cacheInfo['version'],
        'message'         => 'Backup JSON file (MesserHisab_Backup.json) was not found on the server.',
    ]);
}

if (!is_readable(BACKUP_FILE_PATH)) {
    sendJsonResponse(500, [
        'success'         => false,
        'code'            => 'SERVER_ERROR',
        'dataSource'      => 'static',
        'cacheVersion'    => $cacheInfo['version'],
        'message'         => 'Backup JSON file cannot be read due to server file permissions.',
    ]);
}

$rawContent = @file_get_contents(BACKUP_FILE_PATH);
if ($rawContent === false) {
    sendJsonResponse(500, [
        'success'      => false,
        'code'         => 'SERVER_ERROR',
        'dataSource'   => 'static',
        'cacheVersion' => $cacheInfo['version'],
        'message'      => 'Failed to read MesserHisab_Backup.json from server storage.',
    ]);
}

if (strncmp($rawContent, "\xEF\xBB\xBF", 3) === 0) {
    $rawContent = substr($rawContent, 3);
}

if (trim($rawContent) === '') {
    sendJsonResponse(500, [
        'success'      => false,
        'code'         => 'EMPTY_FILE',
        'dataSource'   => 'static',
        'cacheVersion' => $cacheInfo['version'],
        'message'      => 'MesserHisab_Backup.json is empty.',
    ]);
}

try {
    $decoded = json_decode($rawContent, true, 512, JSON_THROW_ON_ERROR);
} catch (JsonException $e) {
    error_log('[MesserHisab backup-data.php] Invalid JSON syntax: ' . $e->getMessage());
    sendJsonResponse(500, [
        'success'      => false,
        'code'         => 'INVALID_JSON_SYNTAX',
        'dataSource'   => 'static',
        'cacheVersion' => $cacheInfo['version'],
        'message'      => 'MesserHisab_Backup.json contains invalid JSON syntax.',
    ]);
}

$structureError = validateMesserHisabBackup($decoded);
if ($structureError !== null) {
    error_log('[MesserHisab backup-data.php] Unexpected JSON structure: ' . $structureError);
    sendJsonResponse(500, [
        'success'      => false,
        'code'         => 'UNEXPECTED_STRUCTURE',
        'dataSource'   => 'static',
        'cacheVersion' => $cacheInfo['version'],
        'message'      => $structureError,
    ]);
}

$mtime = @filemtime(BACKUP_FILE_PATH);
$size = @filesize(BACKUP_FILE_PATH);

sendJsonResponse(200, [
    'success'           => true,
    'dataSource'        => 'static',
    'apiDataEndpoint'   => $apiDataEndpoint,
    'filename'          => BACKUP_FILE_NAME,
    'cacheVersion'      => $cacheInfo['version'],
    'cacheUpdatedAt'    => $cacheInfo['updatedAt'],
    'fileUpdatedAt'     => is_int($mtime) ? date('d M Y, h:i A', $mtime) : '-',
    'fileUpdatedAtUnix' => is_int($mtime) ? $mtime : 0,
    'sizeBytes'         => is_int($size) ? $size : strlen($rawContent),
    'data'              => $decoded,
]);
