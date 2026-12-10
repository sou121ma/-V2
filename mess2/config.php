<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Aiven MySQL Database Configuration
 *
 * Enter ONLY your five Aiven MySQL credentials below.
 * This file is protected from direct public web access by .htaccess and the guard below.
 * For strict CA certificate verification, you may also place Aiven's `ca.pem` in this same folder.
 */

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

$db_host = "YOUR_AIVEN_HOST";
$db_port = "YOUR_AIVEN_PORT";
$db_name = "YOUR_DATABASE_NAME";
$db_user = "YOUR_USERNAME";
$db_pass = "YOUR_PASSWORD";
