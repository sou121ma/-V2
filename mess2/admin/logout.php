<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Admin Logout Handler
 */

require_once dirname(__DIR__) . '/config.php';

startSecureSession();

if (strtoupper((string) ($_SERVER['REQUEST_METHOD'] ?? '')) === 'POST') {
    $csrf = isset($_POST['csrf_token']) ? (string) $_POST['csrf_token'] : '';
    if (verifyCsrfToken($csrf)) {
        $_SESSION = [];
        if (ini_get('session.use_cookies')) {
            $params = session_get_cookie_params();
            setcookie(
                session_name(),
                '',
                time() - 42000,
                $params['path'] ?? '/',
                $params['domain'] ?? '',
                (bool) ($params['secure'] ?? false),
                (bool) ($params['httponly'] ?? true)
            );
        }
        session_destroy();
    }
}

header('Location: ./', true, 303);
exit;
