<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Protected Admin Cache Management Endpoint
 * Endpoint: POST /mess2/admin/cache.php
 *
 * Actions (both require valid admin PHP session + CSRF token):
 * 1. clear_cache  — Bumps website cache-version.json, clears PHP stat/OPcache and stray
 *                   temporary upload files. NEVER deletes MesserHisab_Backup.json or site files.
 * 2. refresh_data — Bypasses caches, re-reads and validates MesserHisab_Backup.json from disk,
 *                   and returns fresh backup details + cache version for the Admin Panel.
 */

require_once dirname(__DIR__) . '/config.php';

startSecureSession();

if (strtoupper((string) ($_SERVER['REQUEST_METHOD'] ?? '')) !== 'POST') {
    header('Allow: POST');
    sendJsonResponse(405, [
        'success' => false,
        'message' => 'Only POST requests are allowed.',
    ]);
}

if (!isAdminAuthenticated()) {
    sendJsonResponse(401, [
        'success' => false,
        'message' => 'Session expired or unauthorized. Please log in again.',
    ]);
}

$submittedCsrf = isset($_POST['csrf_token'])
    ? (string) $_POST['csrf_token']
    : (string) ($_SERVER['HTTP_X_CSRF_TOKEN'] ?? '');

if (!verifyCsrfToken($submittedCsrf)) {
    sendJsonResponse(403, [
        'success' => false,
        'message' => 'Security verification failed (invalid CSRF token). Refresh the page and try again.',
    ]);
}

$action = trim((string) ($_POST['action'] ?? ''));

if ($action === 'clear_cache') {
    $cacheInfo = bumpCacheVersion('manual_clear');
    $backupMeta = getCurrentBackupMetadata();

    if (empty($cacheInfo['persisted'])) {
        sendJsonResponse(500, [
            'success'    => false,
            'message'    => 'Could not update cache-version.json. Check write permissions (755) on the mess2 folder.',
            'cacheInfo'  => $cacheInfo,
            'backupInfo' => $backupMeta,
        ]);
    }

    sendJsonResponse(200, [
        'success'    => true,
        'message'    => 'Website cache cleared successfully! Cache version updated so visitors automatically fetch the latest backup.',
        'cacheInfo'  => $cacheInfo,
        'backupInfo' => $backupMeta,
    ]);
}

if ($action === 'refresh_data') {
    clearstatcache(true);
    $cacheInfo = getCacheVersionInfo();
    $backupMeta = getCurrentBackupMetadata();

    if ($backupMeta === null) {
        sendJsonResponse(404, [
            'success'    => false,
            'code'       => 'FILE_NOT_FOUND',
            'message'    => 'MesserHisab_Backup.json was not found on the server. Upload a backup file first.',
            'cacheInfo'  => $cacheInfo,
            'backupInfo' => null,
        ]);
    }

    if (empty($backupMeta['valid'])) {
        sendJsonResponse(422, [
            'success'    => false,
            'code'       => 'INVALID_BACKUP',
            'message'    => 'MesserHisab_Backup.json exists on the server, but its JSON syntax or structure is invalid.',
            'cacheInfo'  => $cacheInfo,
            'backupInfo' => $backupMeta,
        ]);
    }

    sendJsonResponse(200, [
        'success'    => true,
        'message'    => 'Latest backup data loaded directly from server storage (bypassing cache).',
        'cacheInfo'  => $cacheInfo,
        'backupInfo' => $backupMeta,
    ]);
}

sendJsonResponse(400, [
    'success' => false,
    'message' => 'Invalid cache management action requested.',
]);
