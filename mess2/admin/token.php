<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Protected Admin API Token Management Endpoint
 * Endpoint: POST /mess2/admin/token.php
 *
 * Actions (require authenticated PHP admin session + valid CSRF token):
 * 1. save_token       — Saves the enabled/disabled toggle for Android App Programmatic Upload.
 * 2. regenerate_token — Generates a new cryptographically secure 48-char hex API token on the server
 *                       and persists it immediately (invalidating the previous token).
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
$current = getApiTokenConfig(true);

if ($action === 'save_token') {
    $enabledRaw = strtolower(trim((string) ($_POST['enabled'] ?? '0')));
    $enabled = in_array($enabledRaw, ['1', 'true', 'on', 'yes'], true);

    $tokenToSave = $current['token'];
    if (!isValidApiTokenFormat($tokenToSave)) {
        $tokenToSave = generateSecureApiToken();
    }

    if (!saveApiTokenConfig($enabled, $tokenToSave)) {
        sendJsonResponse(500, [
            'success' => false,
            'message' => 'API Token সংরক্ষণ করা যায়নি। অনুগ্রহ করে mess2 ফোল্ডারের write permission (755) যাচাই করুন।',
        ]);
    }

    $fresh = getApiTokenConfig(false);
    sendJsonResponse(200, [
        'success'     => true,
        'message'     => $enabled
            ? 'API Token সেটিংস সংরক্ষিত হয়েছে। Android App থেকে সরাসরি আপলোড এখন চালু আছে।'
            : 'API Token সেটিংস সংরক্ষিত হয়েছে। Android App সরাসরি আপলোড বন্ধ করা হয়েছে।',
        'tokenConfig' => [
            'enabled'   => $fresh['enabled'],
            'token'     => $fresh['token'],
            'updatedAt' => $fresh['updatedAt'],
        ],
    ]);
}

if ($action === 'regenerate_token') {
    $enabledRaw = strtolower(trim((string) ($_POST['enabled'] ?? ($current['enabled'] ? '1' : '0'))));
    $enabled = in_array($enabledRaw, ['1', 'true', 'on', 'yes'], true);
    $newToken = generateSecureApiToken();

    if (!saveApiTokenConfig($enabled, $newToken)) {
        sendJsonResponse(500, [
            'success' => false,
            'message' => 'নতুন API Token তৈরি করা যায়নি। অনুগ্রহ করে ফোল্ডারের write permission (755) যাচাই করুন।',
        ]);
    }

    $fresh = getApiTokenConfig(false);
    sendJsonResponse(200, [
        'success'     => true,
        'message'     => 'নতুন সিকিউর API Token তৈরি এবং সংরক্ষিত হয়েছে! পুরোনো Token এখন আর কাজ করবে না।',
        'tokenConfig' => [
            'enabled'   => $fresh['enabled'],
            'token'     => $fresh['token'],
            'updatedAt' => $fresh['updatedAt'],
        ],
    ]);
}

sendJsonResponse(400, [
    'success' => false,
    'message' => 'Invalid token management action requested.',
]);
