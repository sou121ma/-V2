<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Protected Admin Data Source & API Endpoint Configuration
 * Endpoint: POST /mess2/admin/data-source.php
 *
 * Actions (require authenticated PHP admin session + valid CSRF token):
 * 1. save_mode     — Switches website between 'live' (API Endpoint) and 'static' (uploaded JSON file).
 * 2. save_endpoint — Validates and saves the API_DATA_ENDPOINT URL used for Live Data fetching.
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
$current = getDataSourceConfig();

if ($action === 'save_mode') {
    $requestedMode = strtolower(trim((string) ($_POST['mode'] ?? '')));
    if ($requestedMode !== 'live' && $requestedMode !== 'static') {
        sendJsonResponse(400, [
            'success' => false,
            'message' => 'অবৈধ ডেটা সোর্স অপশন। Live Data অথবা Static Data নির্বাচন করুন।',
        ]);
    }

    $endpointToKeep = $current['apiDataEndpoint'];
    if (!saveDataSourceConfig($requestedMode, $endpointToKeep)) {
        sendJsonResponse(500, [
            'success' => false,
            'message' => 'ডেটা সোর্স সংরক্ষণ করা যায়নি। mess2 ফোল্ডারের write permission (755) যাচাই করুন।',
        ]);
    }

    $cacheInfo = bumpCacheVersion('data_source_change');
    $fresh = getDataSourceConfig();

    sendJsonResponse(200, [
        'success'          => true,
        'message'          => $requestedMode === 'live'
            ? 'Live Data (API Endpoint) চালু করা হয়েছে! এখন ওয়েবসাইট সরাসরি API Endpoint থেকে ডেটা লোড করবে।'
            : 'Static Data (Uploaded JSON) চালু করা হয়েছে! এখন ওয়েবসাইট আপলোড করা MesserHisab_Backup.json ফাইল থেকে ডেটা দেখাবে।',
        'dataSourceConfig' => $fresh,
        'cacheInfo'        => $cacheInfo,
    ]);
}

if ($action === 'save_endpoint') {
    $rawEndpoint = trim((string) ($_POST['api_data_endpoint'] ?? ''));
    $checked = validateApiDataEndpointUrl($rawEndpoint);
    if (!$checked['valid']) {
        sendJsonResponse(400, [
            'success' => false,
            'message' => $checked['error'],
        ]);
    }

    if (!saveDataSourceConfig($current['mode'], $checked['url'])) {
        sendJsonResponse(500, [
            'success' => false,
            'message' => 'API_DATA_ENDPOINT সংরক্ষণ করা যায়নি। mess2 ফোল্ডারের write permission (755) যাচাই করুন।',
        ]);
    }

    $cacheInfo = bumpCacheVersion('data_source_change');
    $fresh = getDataSourceConfig();

    sendJsonResponse(200, [
        'success'          => true,
        'message'          => 'API_DATA_ENDPOINT URL সফলভাবে সংরক্ষিত হয়েছে!',
        'dataSourceConfig' => $fresh,
        'cacheInfo'        => $cacheInfo,
    ]);
}

sendJsonResponse(400, [
    'success' => false,
    'message' => 'Invalid data source action requested.',
]);
