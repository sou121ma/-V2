<?php
declare(strict_types=1);

/**
 * মেসের হিসাব V2 (Messer Hisab) — Admin Login & JSON Backup Manager
 * Accessible at: /mess2/admin
 *
 * Features:
 * - Password-protected PHP session login (supports both config.php password_hash and first-run browser setup)
 * - CSRF protection on login, setup, upload, and logout
 * - Modern responsive card-based Backup Manager matching the main website design language
 * - Drag & Drop + Browse JSON upload with live progress bar, Bengali success message & 2s redirect
 */

require_once dirname(__DIR__) . '/config.php';

startSecureSession();

sendNoCacheHeaders();
header('X-Frame-Options: SAMEORIGIN');
header('X-Content-Type-Options: nosniff');

$activeCredentials = getActiveAdminCredentials();
$needsFirstRunSetup = ($activeCredentials === null);
$authError = '';
$authSuccess = '';

// Handle POST requests (First-Run Setup OR Login)
if (strtoupper((string) ($_SERVER['REQUEST_METHOD'] ?? '')) === 'POST' && !isAdminAuthenticated()) {
    $submittedCsrf = isset($_POST['csrf_token']) ? (string) $_POST['csrf_token'] : '';
    $action = isset($_POST['action']) ? (string) $_POST['action'] : '';

    if (!verifyCsrfToken($submittedCsrf)) {
        $authError = 'Security token mismatch. Please refresh the page and try again.';
    } elseif ($action === 'setup' && $needsFirstRunSetup) {
        $newUsername = trim((string) ($_POST['username'] ?? 'admin'));
        $newPassword = (string) ($_POST['password'] ?? '');
        $confirmPassword = (string) ($_POST['confirm_password'] ?? '');

        if ($newUsername === '' || strlen($newUsername) > 64) {
            $authError = 'Please enter a valid admin username (1–64 characters).';
        } elseif (strlen($newPassword) < 8) {
            $authError = 'Password must be at least 8 characters long.';
        } elseif ($newPassword !== $confirmPassword) {
            $authError = 'Passwords do not match. Please re-enter carefully.';
        } elseif (!saveFirstRunAdminCredentials($newUsername, $newPassword)) {
            $authError = 'Could not save admin credentials. Ensure the mess2 folder is writable by PHP, or set $ADMIN_PASSWORD_HASH in config.php.';
        } else {
            session_regenerate_id(true);
            $_SESSION['admin_logged_in'] = true;
            $_SESSION['admin_username'] = $newUsername;
            $_SESSION['csrf_token'] = bin2hex(random_bytes(32));
            header('Location: ./', true, 303);
            exit;
        }
    } elseif ($action === 'login' && !$needsFirstRunSetup && $activeCredentials !== null) {
        $attempts = (int) ($_SESSION['login_attempts'] ?? 0);
        $lockUntil = (int) ($_SESSION['login_lock_until'] ?? 0);
        $now = time();

        if ($lockUntil > $now) {
            $waitSec = $lockUntil - $now;
            $authError = "Too many failed attempts. Please wait {$waitSec} seconds and try again.";
        } else {
            $inputUser = trim((string) ($_POST['username'] ?? ''));
            $inputPass = (string) ($_POST['password'] ?? '');

            $validUser = hash_equals($activeCredentials['username'], $inputUser);
            $validPass = password_verify($inputPass, $activeCredentials['password_hash']);

            if ($validUser && $validPass) {
                session_regenerate_id(true);
                $_SESSION['admin_logged_in'] = true;
                $_SESSION['admin_username'] = $activeCredentials['username'];
                $_SESSION['login_attempts'] = 0;
                $_SESSION['login_lock_until'] = 0;
                $_SESSION['csrf_token'] = bin2hex(random_bytes(32));
                header('Location: ./', true, 303);
                exit;
            } else {
                $attempts++;
                $_SESSION['login_attempts'] = $attempts;
                if ($attempts >= 5) {
                    $_SESSION['login_lock_until'] = $now + 60;
                    $_SESSION['login_attempts'] = 0;
                }
                usleep(400000); // 400ms slowdown against brute-force guessing
                $authError = 'Invalid username or password. Please try again.';
            }
        }
    }
}

$isLoggedIn = isAdminAuthenticated();
$csrfToken = getCsrfToken();
$currentBackup = $isLoggedIn ? getCurrentBackupMetadata() : null;
$cacheInfo = $isLoggedIn ? getCacheVersionInfo() : null;
$dataSourceConfig = $isLoggedIn ? getDataSourceConfig() : null;
$dirWritable = is_dir(BACKUP_DATA_DIR) && is_writable(BACKUP_DATA_DIR);
$uploadsEnabled = (bool) ini_get('file_uploads');

function e(string $value): string
{
    return htmlspecialchars($value, ENT_QUOTES | ENT_SUBSTITUTE, 'UTF-8');
}

function formatBytesHuman(int $bytes): string
{
    if ($bytes < 1024) {
        return $bytes . ' B';
    }
    if ($bytes < 1048576) {
        return number_format($bytes / 1024, 1) . ' KB';
    }
    return number_format($bytes / 1048576, 2) . ' MB';
}

function formatCacheReasonLabel(string $reason): string
{
    if ($reason === 'backup_upload') {
        return 'Backup Uploaded';
    }
    if ($reason === 'manual_clear') {
        return 'Manual Cache Clear';
    }
    if ($reason === 'data_source_change') {
        return 'Data Source Updated';
    }
    return 'Initial';
}
?>
<!DOCTYPE html>
<html lang="bn">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover" />
  <meta name="theme-color" content="#0D244F" />
  <meta name="robots" content="noindex, nofollow" />
  <title>Backup Manager — <?php echo e(APP_DISPLAY_NAME); ?></title>
  <link rel="preconnect" href="https://fonts.googleapis.com" />
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin />
  <link href="https://fonts.googleapis.com/css2?family=Hind+Siliguri:wght@400;500;600;700&family=Inter:wght@400;500;600;700;800&display=swap" rel="stylesheet" />
  <link rel="stylesheet" href="../style.css" />
  <style>
    /* Admin Backup Manager styling aligned with Messer Hisab Navy & Soft Blue theme */
    .admin-page {
      min-height: 100vh;
      display: flex;
      flex-direction: column;
      background: var(--bg-app);
    }

    .admin-topbar {
      background: linear-gradient(135deg, var(--navy-primary), var(--navy-grad-end));
      color: var(--white);
      padding: 18px 20px;
      box-shadow: var(--shadow-md);
    }

    .admin-topbar-inner {
      max-width: 820px;
      margin: 0 auto;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      flex-wrap: wrap;
    }

    .admin-brand {
      display: flex;
      align-items: center;
      gap: 12px;
    }

    .admin-brand-badge {
      width: 44px;
      height: 44px;
      border-radius: 12px;
      background: rgba(255, 255, 255, 0.16);
      border: 1px solid rgba(255, 255, 255, 0.25);
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: 20px;
      font-weight: 800;
      color: var(--white);
      flex-shrink: 0;
    }

    .admin-brand-app {
      font-size: 13px;
      font-weight: 600;
      color: var(--soft-blue);
      letter-spacing: 0.01em;
    }

    .admin-brand-heading {
      margin: 0;
      font-size: 22px;
      font-weight: 800;
      line-height: 1.2;
      color: var(--white);
    }

    .admin-brand-sub {
      margin: 2px 0 0;
      font-size: 13px;
      color: rgba(215, 233, 255, 0.9);
    }

    .admin-top-actions {
      display: flex;
      align-items: center;
      gap: 8px;
      flex-wrap: wrap;
    }

    .admin-top-btn {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 9px 14px;
      border-radius: 10px;
      font-size: 13px;
      font-weight: 600;
      text-decoration: none;
      cursor: pointer;
      transition: background 0.18s ease, transform 0.12s ease;
      border: 1px solid rgba(255, 255, 255, 0.28);
      background: rgba(255, 255, 255, 0.12);
      color: var(--white);
    }

    .admin-top-btn:hover {
      background: rgba(255, 255, 255, 0.22);
    }

    .admin-top-btn.danger {
      background: rgba(220, 38, 38, 0.22);
      border-color: rgba(254, 202, 202, 0.4);
    }

    .admin-top-btn.danger:hover {
      background: rgba(220, 38, 38, 0.38);
    }

    .admin-container {
      width: 100%;
      max-width: 820px;
      margin: 0 auto;
      padding: 24px 16px 40px;
      flex: 1;
      display: flex;
      flex-direction: column;
      gap: 18px;
    }

    .admin-container.centered {
      max-width: 460px;
      justify-content: center;
    }

    .admin-card {
      background: var(--white);
      border: 1px solid rgba(203, 213, 225, 0.7);
      border-radius: var(--radius-lg);
      box-shadow: var(--shadow-sm);
      padding: 22px;
    }

    .admin-card-title {
      margin: 0 0 4px;
      font-size: 18px;
      font-weight: 700;
      color: var(--navy-primary);
      display: flex;
      align-items: center;
      gap: 8px;
    }

    .admin-card-desc {
      margin: 0 0 18px;
      font-size: 13.5px;
      color: var(--text-secondary);
    }

    .form-group {
      margin-bottom: 14px;
    }

    .form-label {
      display: block;
      font-size: 13px;
      font-weight: 600;
      color: var(--navy-primary);
      margin-bottom: 6px;
    }

    .form-input-wrap {
      position: relative;
      display: flex;
      align-items: center;
    }

    .form-input {
      width: 100%;
      padding: 11px 14px;
      border-radius: 10px;
      border: 1.5px solid var(--outline);
      font-size: 14.5px;
      color: var(--text-primary);
      background: var(--white);
      transition: border-color 0.16s ease, box-shadow 0.16s ease;
    }

    .form-input:focus {
      outline: none;
      border-color: var(--accent-blue);
      box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.14);
    }

    .toggle-pw-btn {
      position: absolute;
      right: 10px;
      background: transparent;
      border: none;
      color: var(--text-secondary);
      font-size: 12.5px;
      font-weight: 600;
      cursor: pointer;
      padding: 6px 8px;
      border-radius: 6px;
    }

    .toggle-pw-btn:hover {
      background: var(--ice-blue);
      color: var(--navy-primary);
    }

    .admin-primary-btn {
      width: 100%;
      min-height: 48px;
      padding: 12px 18px;
      border: none;
      border-radius: 12px;
      background: linear-gradient(135deg, var(--navy-primary), var(--navy-grad-end));
      color: var(--white);
      font-size: 15px;
      font-weight: 700;
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 8px;
      transition: opacity 0.18s ease, transform 0.12s ease;
    }

    .admin-primary-btn:hover:not(:disabled) {
      opacity: 0.94;
    }

    .admin-primary-btn:active:not(:disabled) {
      transform: scale(0.99);
    }

    .admin-primary-btn:disabled {
      opacity: 0.52;
      cursor: not-allowed;
    }

    .admin-outline-btn {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 6px;
      min-height: 42px;
      padding: 9px 16px;
      border-radius: 10px;
      border: 1.5px solid var(--navy-primary);
      background: var(--white);
      color: var(--navy-primary);
      font-size: 14px;
      font-weight: 700;
      cursor: pointer;
      transition: background 0.16s ease;
    }

    .admin-outline-btn:hover {
      background: var(--ice-blue);
    }

    .alert-box {
      border-radius: 12px;
      padding: 13px 15px;
      font-size: 13.5px;
      font-weight: 600;
      display: flex;
      align-items: flex-start;
      gap: 10px;
      margin-bottom: 16px;
    }

    .alert-box.error {
      background: var(--pay-red-bg);
      color: var(--pay-red);
      border: 1px solid rgba(220, 38, 38, 0.25);
    }

    .alert-box.warning {
      background: var(--amber-bg);
      color: #92400E;
      border: 1px solid rgba(217, 119, 6, 0.3);
    }

    .alert-box.info {
      background: var(--ice-blue);
      color: var(--navy-primary);
      border: 1px solid rgba(37, 99, 235, 0.22);
    }

    .alert-box.success {
      background: var(--get-green-bg);
      color: var(--get-green);
      border: 1px solid rgba(21, 128, 61, 0.28);
    }

    /* Drag & Drop Upload Zone */
    .drop-zone {
      border: 2px dashed #93B4E8;
      border-radius: var(--radius-lg);
      background: linear-gradient(180deg, #F8FBFF 0%, var(--ice-blue) 100%);
      padding: 32px 20px;
      text-align: center;
      cursor: pointer;
      transition: border-color 0.18s ease, background 0.18s ease, transform 0.14s ease;
    }

    .drop-zone:hover,
    .drop-zone.drag-over {
      border-color: var(--accent-blue);
      background: #E4F0FF;
      transform: translateY(-1px);
    }

    .drop-zone-icon {
      width: 56px;
      height: 56px;
      margin: 0 auto 12px;
      border-radius: 16px;
      background: var(--white);
      color: var(--navy-primary);
      display: flex;
      align-items: center;
      justify-content: center;
      box-shadow: var(--shadow-sm);
    }

    .drop-zone-title {
      margin: 0 0 4px;
      font-size: 16px;
      font-weight: 700;
      color: var(--navy-primary);
    }

    .drop-zone-sub {
      margin: 0 0 16px;
      font-size: 13px;
      color: var(--text-secondary);
    }

    .selected-file-pill {
      margin-top: 16px;
      padding: 12px 14px;
      border-radius: 12px;
      background: var(--ice-blue);
      border: 1px solid rgba(37, 99, 235, 0.24);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
    }

    .selected-file-meta {
      display: flex;
      align-items: center;
      gap: 10px;
      min-width: 0;
    }

    .selected-file-name {
      font-size: 14px;
      font-weight: 700;
      color: var(--navy-primary);
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .selected-file-size {
      font-size: 12px;
      color: var(--text-secondary);
    }

    .clear-file-btn {
      border: none;
      background: transparent;
      color: var(--pay-red);
      font-size: 13px;
      font-weight: 700;
      cursor: pointer;
      padding: 6px 8px;
      border-radius: 8px;
      flex-shrink: 0;
    }

    .clear-file-btn:hover {
      background: var(--pay-red-bg);
    }

    /* Progress Bar */
    .progress-wrap {
      margin-top: 16px;
      padding: 14px;
      border-radius: 12px;
      background: var(--ice-blue);
      border: 1px solid rgba(37, 99, 235, 0.2);
    }

    .progress-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      font-size: 13px;
      font-weight: 700;
      color: var(--navy-primary);
      margin-bottom: 8px;
    }

    .progress-track {
      height: 10px;
      border-radius: 999px;
      background: #CBD5E1;
      overflow: hidden;
    }

    .progress-fill {
      height: 100%;
      width: 0%;
      border-radius: 999px;
      background: linear-gradient(90deg, var(--accent-blue), var(--navy-primary));
      transition: width 0.2s ease;
    }

    /* Success Banner */
    .upload-success-card {
      margin-top: 18px;
      padding: 20px;
      border-radius: 14px;
      background: var(--get-green-bg);
      border: 1.5px solid rgba(21, 128, 61, 0.35);
      text-align: center;
    }

    .upload-success-icon {
      width: 48px;
      height: 48px;
      margin: 0 auto 10px;
      border-radius: 50%;
      background: var(--get-green);
      color: var(--white);
      display: flex;
      align-items: center;
      justify-content: center;
    }

    .upload-success-title {
      margin: 0 0 6px;
      font-size: 19px;
      font-weight: 800;
      color: var(--get-green);
    }

    .upload-success-sub {
      margin: 0 0 10px;
      font-size: 14.5px;
      font-weight: 600;
      color: #166534;
    }

    .upload-redirect-note {
      margin: 0;
      font-size: 12.5px;
      color: var(--text-secondary);
    }

    /* Current Backup Info Grid */
    .backup-stats-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 10px;
    }

    @media (min-width: 640px) {
      .backup-stats-grid {
        grid-template-columns: repeat(4, minmax(0, 1fr));
      }
    }

    .backup-stat-tile {
      padding: 12px;
      border-radius: 12px;
      background: var(--bg-app);
      border: 1px solid rgba(203, 213, 225, 0.65);
    }

    .backup-stat-label {
      font-size: 11.5px;
      font-weight: 600;
      color: var(--text-secondary);
      margin-bottom: 3px;
    }

    .backup-stat-val {
      font-size: 15px;
      font-weight: 800;
      color: var(--navy-primary);
      word-break: break-word;
    }

    .admin-footer-note {
      text-align: center;
      font-size: 12px;
      color: var(--text-secondary);
      padding: 12px 16px 24px;
    }

    .back-link {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      margin-top: 14px;
      font-size: 13.5px;
      font-weight: 600;
      color: var(--navy-primary);
      text-decoration: none;
    }

    .back-link:hover {
      text-decoration: underline;
    }

    .cache-meta-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
      gap: 10px;
      margin-bottom: 16px;
    }

    .cache-actions-row {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
      gap: 12px;
      margin-top: 14px;
    }

    .admin-cache-btn {
      width: 100%;
      min-height: 48px;
      padding: 12px 18px;
      border-radius: 12px;
      font-family: inherit;
      font-size: 14.5px;
      font-weight: 700;
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 8px;
      transition: background 0.16s ease, border-color 0.16s ease, transform 0.1s ease, opacity 0.16s ease;
    }

    .admin-cache-btn:active:not(:disabled) {
      transform: scale(0.99);
    }

    .admin-cache-btn:disabled {
      opacity: 0.58;
      cursor: not-allowed;
    }

    .admin-cache-btn.primary {
      background: var(--navy-primary);
      color: #ffffff;
      border: 1.5px solid var(--navy-primary);
    }

    .admin-cache-btn.primary:hover:not(:disabled) {
      background: var(--navy-dark);
      border-color: var(--navy-dark);
    }

    .admin-cache-btn.secondary {
      background: var(--surface-soft-blue);
      color: var(--navy-primary);
      border: 1.5px solid #cbd9f0;
    }

    .admin-cache-btn.secondary:hover:not(:disabled) {
      background: #e1ecff;
      border-color: var(--navy-primary);
    }

    .cache-safety-note {
      margin-top: 12px;
      font-size: 12.5px;
      color: var(--text-secondary);
      line-height: 1.55;
    }

    /* Data Source Mode & API Endpoint Configuration Cards */
    .card-header-with-badge {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
      flex-wrap: wrap;
      margin-bottom: 4px;
    }

    .card-header-with-badge .admin-card-title {
      margin: 0;
    }

    .mode-status-badge {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 4px 11px;
      border-radius: 999px;
      font-size: 12px;
      font-weight: 700;
      flex-shrink: 0;
    }

    .mode-status-badge.live {
      background: var(--get-green-bg);
      color: var(--get-green);
      border: 1px solid rgba(21, 128, 61, 0.28);
    }

    .mode-status-badge.static {
      background: var(--ice-blue);
      color: var(--navy-primary);
      border: 1px solid rgba(37, 99, 235, 0.25);
    }

    .datasource-options-grid {
      display: grid;
      grid-template-columns: 1fr;
      gap: 10px;
      margin-bottom: 16px;
    }

    @media (min-width: 640px) {
      .datasource-options-grid {
        grid-template-columns: 1fr 1fr;
      }
    }

    .datasource-option-card {
      position: relative;
      display: flex;
      align-items: flex-start;
      gap: 12px;
      padding: 14px;
      border-radius: 14px;
      border: 1.5px solid var(--outline);
      background: #F8FAFC;
      cursor: pointer;
      transition: border-color 0.16s ease, background 0.16s ease, box-shadow 0.16s ease;
    }

    .datasource-option-card:hover {
      border-color: var(--accent-blue);
      background: #F1F7FF;
    }

    .datasource-option-card.selected {
      border-color: var(--navy-primary);
      background: var(--ice-blue);
      box-shadow: 0 0 0 3px rgba(13, 36, 79, 0.08);
    }

    .datasource-radio {
      width: 19px;
      height: 19px;
      margin-top: 2px;
      accent-color: var(--navy-primary);
      cursor: pointer;
      flex-shrink: 0;
    }

    .datasource-option-title {
      font-size: 14.5px;
      font-weight: 700;
      color: var(--navy-primary);
      margin-bottom: 4px;
    }

    .datasource-option-desc {
      font-size: 12.5px;
      color: var(--text-secondary);
      line-height: 1.45;
    }

    .endpoint-input-mono {
      font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
      font-size: 13px;
      font-weight: 600;
    }

    .endpoint-actions-row {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
      gap: 10px;
      margin-top: 14px;
    }
  </style>
</head>
<body>
  <div class="admin-page">
    <header class="admin-topbar">
      <div class="admin-topbar-inner">
        <div class="admin-brand">
          <div class="admin-brand-badge" aria-hidden="true">মে</div>
          <div>
            <div class="admin-brand-app"><?php echo e(APP_DISPLAY_NAME); ?></div>
            <h1 class="admin-brand-heading">Backup Manager</h1>
            <p class="admin-brand-sub">Manage your latest application backup.</p>
          </div>
        </div>

        <div class="admin-top-actions">
          <a class="admin-top-btn" href="../">
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <path d="M3 10.5 12 3l9 7.5"></path>
              <path d="M5 9.5V20a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1V9.5"></path>
            </svg>
            View Website
          </a>

          <?php if ($isLoggedIn): ?>
            <form method="post" action="logout.php" style="margin:0;">
              <input type="hidden" name="csrf_token" value="<?php echo e($csrfToken); ?>" />
              <button type="submit" class="admin-top-btn danger">
                <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                  <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"></path>
                  <polyline points="16 17 21 12 16 7"></polyline>
                  <line x1="21" y1="12" x2="9" y2="12"></line>
                </svg>
                Logout
              </button>
            </form>
          <?php endif; ?>
        </div>
      </div>
    </header>

    <?php if (!$isLoggedIn): ?>
      <main class="admin-container centered">
        <section class="admin-card">
          <?php if ($needsFirstRunSetup): ?>
            <h2 class="admin-card-title">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <rect x="3" y="11" width="18" height="11" rx="2" ry="2"></rect>
                <path d="M7 11V7a5 5 0 0 1 10 0v4"></path>
              </svg>
              First-Time Admin Setup
            </h2>
            <p class="admin-card-desc">
              Create your admin login password to protect Backup Manager. Your password is stored securely as a PHP hash on the server.
            </p>

            <?php if ($authError !== ''): ?>
              <div class="alert-box error" role="alert"><?php echo e($authError); ?></div>
            <?php endif; ?>

            <?php if (!$dirWritable): ?>
              <div class="alert-box warning" role="alert">
                The <code>mess2/</code> directory is currently not writable. Enable write permissions (755) in your hosting panel, or set <code>$ADMIN_PASSWORD_HASH</code> directly in <code>config.php</code>.
              </div>
            <?php endif; ?>

            <form method="post" action="./" autocomplete="off">
              <input type="hidden" name="csrf_token" value="<?php echo e($csrfToken); ?>" />
              <input type="hidden" name="action" value="setup" />

              <div class="form-group">
                <label class="form-label" for="setupUsername">Admin Username</label>
                <input
                  id="setupUsername"
                  name="username"
                  type="text"
                  class="form-input"
                  value="admin"
                  required
                  maxlength="64"
                />
              </div>

              <div class="form-group">
                <label class="form-label" for="setupPassword">New Admin Password (min 8 chars)</label>
                <div class="form-input-wrap">
                  <input
                    id="setupPassword"
                    name="password"
                    type="password"
                    class="form-input"
                    required
                    minlength="8"
                    placeholder="Enter a strong password"
                  />
                  <button type="button" class="toggle-pw-btn" data-target="setupPassword">Show</button>
                </div>
              </div>

              <div class="form-group">
                <label class="form-label" for="setupConfirmPassword">Confirm Password</label>
                <div class="form-input-wrap">
                  <input
                    id="setupConfirmPassword"
                    name="confirm_password"
                    type="password"
                    class="form-input"
                    required
                    minlength="8"
                    placeholder="Re-enter password"
                  />
                  <button type="button" class="toggle-pw-btn" data-target="setupConfirmPassword">Show</button>
                </div>
              </div>

              <button type="submit" class="admin-primary-btn">
                Set Admin Password &amp; Continue
              </button>
            </form>
          <?php else: ?>
            <h2 class="admin-card-title">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <rect x="3" y="11" width="18" height="11" rx="2" ry="2"></rect>
                <path d="M7 11V7a5 5 0 0 1 10 0v4"></path>
              </svg>
              Admin Login
            </h2>
            <p class="admin-card-desc">
              Sign in to upload and update the latest <strong><?php echo e(BACKUP_FILE_NAME); ?></strong> backup file.
            </p>

            <?php if ($authError !== ''): ?>
              <div class="alert-box error" role="alert"><?php echo e($authError); ?></div>
            <?php endif; ?>

            <form method="post" action="./">
              <input type="hidden" name="csrf_token" value="<?php echo e($csrfToken); ?>" />
              <input type="hidden" name="action" value="login" />

              <div class="form-group">
                <label class="form-label" for="loginUsername">Username</label>
                <input
                  id="loginUsername"
                  name="username"
                  type="text"
                  class="form-input"
                  value="admin"
                  required
                  autocomplete="username"
                />
              </div>

              <div class="form-group">
                <label class="form-label" for="loginPassword">Password</label>
                <div class="form-input-wrap">
                  <input
                    id="loginPassword"
                    name="password"
                    type="password"
                    class="form-input"
                    required
                    autocomplete="current-password"
                    placeholder="Enter admin password"
                  />
                  <button type="button" class="toggle-pw-btn" data-target="loginPassword">Show</button>
                </div>
              </div>

              <button type="submit" class="admin-primary-btn">
                Sign In to Backup Manager
              </button>
            </form>
          <?php endif; ?>

          <div style="text-align:center;">
            <a class="back-link" href="../">&larr; Back to <?php echo e(APP_DISPLAY_NAME); ?> Website</a>
          </div>
        </section>
      </main>
    <?php else: ?>
      <main class="admin-container">
        <?php if (!$uploadsEnabled || !$dirWritable): ?>
          <div class="alert-box warning" role="alert">
            <div>
              <strong>Hosting Permission Notice:</strong>
              <?php if (!$uploadsEnabled): ?>
                PHP <code>file_uploads</code> appears disabled on this host.
              <?php endif; ?>
              <?php if (!$dirWritable): ?>
                The website directory is not writable by PHP. Please set write permissions (<code>755</code>) on the <code>mess2/</code> folder in your hosting file manager.
              <?php endif; ?>
            </div>
          </div>
        <?php endif; ?>

        <!-- Current Active Backup Card -->
        <section class="admin-card">
          <h2 class="admin-card-title">
            <svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"></path>
              <polyline points="14 2 14 8 20 8"></polyline>
            </svg>
            Current Website Backup
          </h2>
          <p class="admin-card-desc">
            Fixed live file: <strong><?php echo e(BACKUP_FILE_NAME); ?></strong> &bull; Every new upload safely replaces this single file.
          </p>

          <div class="backup-stats-grid<?php echo $currentBackup === null ? ' hidden' : ''; ?>" id="backupStatsGrid">
            <div class="backup-stat-tile">
              <div class="backup-stat-label">Last Updated</div>
              <div class="backup-stat-val" id="statUpdatedAt"><?php echo $currentBackup !== null ? e($currentBackup['updatedAt']) : '--'; ?></div>
            </div>
            <div class="backup-stat-tile">
              <div class="backup-stat-label">File Size</div>
              <div class="backup-stat-val" id="statFileSize"><?php echo $currentBackup !== null ? e(formatBytesHuman((int) $currentBackup['sizeBytes'])) : '--'; ?></div>
            </div>
            <div class="backup-stat-tile">
              <div class="backup-stat-label">Members / Periods</div>
              <div class="backup-stat-val" id="statMembersPeriods"><?php echo $currentBackup !== null ? ((int) $currentBackup['members'] . ' / ' . (int) $currentBackup['periods']) : '0 / 0'; ?></div>
            </div>
            <div class="backup-stat-tile">
              <div class="backup-stat-label">Expenses / Meals</div>
              <div class="backup-stat-val" id="statExpensesMeals"><?php echo $currentBackup !== null ? ((int) $currentBackup['expenses'] . ' / ' . (int) $currentBackup['meals']) : '0 / 0'; ?></div>
            </div>
          </div>

          <div class="alert-box info<?php echo $currentBackup !== null ? ' hidden' : ''; ?>" id="noBackupAlert" style="margin-bottom:0;">
            No <code><?php echo e(BACKUP_FILE_NAME); ?></code> file found yet. Upload your first JSON backup exported from the Android app below.
          </div>
        </section>

        <!-- Website Cache Management Card -->
        <section class="admin-card" id="cacheManagementCard">
          <h2 class="admin-card-title">
            <svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <polyline points="23 4 23 10 17 10"></polyline>
              <polyline points="1 20 1 14 7 14"></polyline>
              <path d="M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15"></path>
            </svg>
            Website Cache Management
          </h2>
          <p class="admin-card-desc">
            Invalidate cached JSON responses so visitors always load the latest <strong><?php echo e(BACKUP_FILE_NAME); ?></strong> without needing Incognito mode.
          </p>

          <div class="cache-meta-grid">
            <div class="backup-stat-tile">
              <div class="backup-stat-label">Active Cache Version</div>
              <div class="backup-stat-val" id="cacheVersionVal">v<?php echo e((string) ($cacheInfo['version'] ?? '1')); ?></div>
            </div>
            <div class="backup-stat-tile">
              <div class="backup-stat-label">Last Cache Refresh</div>
              <div class="backup-stat-val" id="cacheUpdatedAtVal"><?php echo e((string) ($cacheInfo['updatedAt'] ?? '--')); ?> (<?php echo e(formatCacheReasonLabel((string) ($cacheInfo['reason'] ?? 'initial'))); ?>)</div>
            </div>
          </div>

          <div class="alert-box hidden" id="cacheActionBanner" role="status" aria-live="polite" style="margin-bottom:0;">
            <span id="cacheActionText"></span>
          </div>

          <div class="cache-actions-row">
            <button type="button" class="admin-cache-btn primary" id="clearCacheBtn">
              <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <path d="M3 6h18"></path>
                <path d="M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"></path>
                <path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6"></path>
              </svg>
              Clear Website Cache
            </button>
            <button type="button" class="admin-cache-btn secondary" id="refreshDataAdminBtn">
              <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" aria-hidden="true">
                <polyline points="23 4 23 10 17 10"></polyline>
                <polyline points="1 20 1 14 7 14"></polyline>
                <path d="M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15"></path>
              </svg>
              Refresh Website Data
            </button>
          </div>

          <p class="cache-safety-note">
            Safe operation: Clearing website cache only updates <code>cache-version.json</code> and clears temporary/stat caches. It never deletes <code><?php echo e(BACKUP_FILE_NAME); ?></code> or any website files.
          </p>
        </section>

        <!-- JSON Backup Upload Card -->
        <section class="admin-card">
          <h2 class="admin-card-title">
            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"></path>
              <polyline points="17 8 12 3 7 8"></polyline>
              <line x1="12" y1="3" x2="12" y2="15"></line>
            </svg>
            Upload JSON Backup
          </h2>
          <p class="admin-card-desc">
            Select or drag &amp; drop any backup JSON exported from <strong><?php echo e(APP_DISPLAY_NAME); ?></strong>. It will be validated and saved as <code><?php echo e(BACKUP_FILE_NAME); ?></code>.
          </p>

          <form id="backupUploadForm" method="post" action="upload.php" enctype="multipart/form-data">
            <input type="hidden" id="csrfTokenInput" name="csrf_token" value="<?php echo e($csrfToken); ?>" />
            <input
              type="file"
              id="backupFileInput"
              name="backup_file"
              accept=".json,application/json"
              class="hidden"
            />

            <div class="drop-zone" id="dropZone" role="button" tabindex="0" aria-label="Drag and drop JSON backup file or click Browse File">
              <div class="drop-zone-icon" aria-hidden="true">
                <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                  <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"></path>
                  <polyline points="17 8 12 3 7 8"></polyline>
                  <line x1="12" y1="3" x2="12" y2="15"></line>
                </svg>
              </div>
              <p class="drop-zone-title">Drag &amp; drop your JSON backup file here</p>
              <p class="drop-zone-sub">Any .json filename accepted (max 10 MB) &bull; Renamed automatically to <?php echo e(BACKUP_FILE_NAME); ?></p>
              <button type="button" class="admin-outline-btn" id="browseFileBtn">
                Browse File
              </button>
            </div>

            <!-- Selected File Display -->
            <div class="selected-file-pill hidden" id="selectedFileBox">
              <div class="selected-file-meta">
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#0D244F" stroke-width="2" aria-hidden="true">
                  <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"></path>
                  <polyline points="14 2 14 8 20 8"></polyline>
                </svg>
                <div style="min-width:0;">
                  <div class="selected-file-name" id="selectedFileName"></div>
                  <div class="selected-file-size" id="selectedFileSize"></div>
                </div>
              </div>
              <button type="button" class="clear-file-btn" id="clearFileBtn">Remove</button>
            </div>

            <!-- Upload Progress Indicator -->
            <div class="progress-wrap hidden" id="uploadProgressBox" aria-live="polite">
              <div class="progress-header">
                <span id="uploadProgressLabel">Uploading &amp; validating JSON backup...</span>
                <span id="uploadProgressPercent">0%</span>
              </div>
              <div class="progress-track">
                <div class="progress-fill" id="uploadProgressBar"></div>
              </div>
            </div>

            <!-- Error Message Box -->
            <div class="alert-box error hidden" id="uploadErrorBox" role="alert" style="margin-top:16px;margin-bottom:0;">
              <span id="uploadErrorText"></span>
            </div>

            <!-- Success Message Box -->
            <div class="upload-success-card hidden" id="uploadSuccessBox" role="status" aria-live="polite">
              <div class="upload-success-icon" aria-hidden="true">
                <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6">
                  <polyline points="20 6 9 17 4 12"></polyline>
                </svg>
              </div>
              <h3 class="upload-success-title" id="uploadSuccessTitle">ব্যাকআপ সফলভাবে আপডেট হয়েছে!</h3>
              <p class="upload-success-sub" id="uploadSuccessSub">আপনার Website-এর তথ্য এখন সর্বশেষ Backup অনুযায়ী আপডেট হয়েছে।</p>
              <p class="upload-redirect-note" id="uploadRedirectNote">Redirecting to website in 2 seconds...</p>
            </div>

            <div style="margin-top:18px;">
              <button type="submit" class="admin-primary-btn" id="uploadSubmitBtn" disabled>
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true">
                  <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"></path>
                  <polyline points="17 8 12 3 7 8"></polyline>
                  <line x1="12" y1="3" x2="12" y2="15"></line>
                </svg>
                Upload Backup
              </button>
            </div>
          </form>
        </section>

        <!-- Website Data Source Selection Card (Live Data vs Static Data) -->
        <section class="admin-card" id="dataSourceModeCard">
          <div class="card-header-with-badge">
            <h2 class="admin-card-title">
              <svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <ellipse cx="12" cy="5" rx="9" ry="3"></ellipse>
                <path d="M21 12c0 1.66-4 3-9 3s-9-1.34-9-3"></path>
                <path d="M3 5v14c0 1.66 4 3 9 3s9-1.34 9-3V5"></path>
              </svg>
              Website Data Source (ডেটা সোর্স নির্বাচন)
            </h2>
            <span
              class="mode-status-badge <?php echo ($dataSourceConfig['mode'] ?? 'static') === 'live' ? 'live' : 'static'; ?>"
              id="dataSourceModeBadge"
            >
              <?php echo ($dataSourceConfig['mode'] ?? 'static') === 'live' ? 'Live Data (API)' : 'Static Data (JSON)'; ?>
            </span>
          </div>
          <p class="admin-card-desc">
            ওয়েবসাইটে হিসাবের তথ্য দেখানোর জন্য Live Data (API Endpoint) অথবা Static Data (আপলোড করা JSON ফাইল) নির্বাচন করুন।
          </p>

          <div class="datasource-options-grid" role="radiogroup" aria-label="Select Website Data Source">
            <label
              class="datasource-option-card <?php echo ($dataSourceConfig['mode'] ?? 'static') === 'live' ? 'selected' : ''; ?>"
              id="optionCardLive"
              for="dataSourceRadioLive"
            >
              <input
                type="radio"
                id="dataSourceRadioLive"
                name="data_source_mode"
                value="live"
                class="datasource-radio"
                <?php echo ($dataSourceConfig['mode'] ?? 'static') === 'live' ? 'checked' : ''; ?>
              />
              <div>
                <div class="datasource-option-title">Live Data (API Endpoint)</div>
                <div class="datasource-option-desc">
                  কনফিগার করা <code>API_DATA_ENDPOINT</code> URL থেকে সরাসরি সর্বশেষ লাইভ JSON ডেটা ফেচ করে দেখাবে।
                </div>
              </div>
            </label>

            <label
              class="datasource-option-card <?php echo ($dataSourceConfig['mode'] ?? 'static') !== 'live' ? 'selected' : ''; ?>"
              id="optionCardStatic"
              for="dataSourceRadioStatic"
            >
              <input
                type="radio"
                id="dataSourceRadioStatic"
                name="data_source_mode"
                value="static"
                class="datasource-radio"
                <?php echo ($dataSourceConfig['mode'] ?? 'static') !== 'live' ? 'checked' : ''; ?>
              />
              <div>
                <div class="datasource-option-title">Static Data (Uploaded JSON)</div>
                <div class="datasource-option-desc">
                  সার্ভারে আপলোড করা <code><?php echo e(BACKUP_FILE_NAME); ?></code> ফাইল থেকে ডেটা দেখাবে।
                </div>
              </div>
            </label>
          </div>

          <div class="alert-box hidden" id="dataSourceModeBanner" role="status" aria-live="polite" style="margin-bottom:14px;">
            <span id="dataSourceModeBannerText"></span>
          </div>

          <button type="button" class="admin-primary-btn" id="saveDataSourceModeBtn">
            Save Data Source (সেভ করুন)
          </button>
        </section>

        <!-- API_DATA_ENDPOINT Configuration Card -->
        <section class="admin-card" id="apiEndpointConfigCard">
          <h2 class="admin-card-title">
            <svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <circle cx="12" cy="12" r="10"></circle>
              <line x1="2" y1="12" x2="22" y2="12"></line>
              <path d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z"></path>
            </svg>
            Configure API_DATA_ENDPOINT URL
          </h2>
          <p class="admin-card-desc">
            <strong>Live Data</strong> মোডে যে API Endpoint URL থেকে JSON ডেটা ফেচ করা হবে তা এখানে সেট ও টেস্ট করুন।
          </p>

          <div class="form-group" style="margin-bottom:0;">
            <label class="form-label" for="apiDataEndpointInput">API_DATA_ENDPOINT URL</label>
            <input
              type="url"
              id="apiDataEndpointInput"
              class="form-input endpoint-input-mono"
              value="<?php echo e((string) ($dataSourceConfig['apiDataEndpoint'] ?? DEFAULT_API_DATA_ENDPOINT)); ?>"
              placeholder="https://sou121ma.thsite.top/messV2/api/get-data.php"
              autocomplete="off"
              spellcheck="false"
            />
          </div>

          <div class="alert-box hidden" id="apiEndpointBanner" role="status" aria-live="polite" style="margin-top:14px;margin-bottom:0;">
            <span id="apiEndpointBannerText"></span>
          </div>

          <div class="endpoint-actions-row">
            <button type="button" class="admin-primary-btn" id="saveApiEndpointBtn">
              Save Endpoint URL (সেভ করুন)
            </button>
            <button type="button" class="admin-outline-btn" id="testApiEndpointBtn" style="min-height:48px;border-radius:12px;">
              Test Endpoint (যাচাই করুন)
            </button>
          </div>

          <p class="cache-safety-note">
            ডিফল্ট URL: <code><?php echo e(DEFAULT_API_DATA_ENDPOINT); ?></code> &bull; শুধুমাত্র বৈধ <code>https://</code> বা <code>http://</code> JSON API Endpoint সংরক্ষণ করা যাবে।
          </p>
        </section>
      </main>
    <?php endif; ?>

    <footer class="admin-footer-note">
      <?php echo e(APP_DISPLAY_NAME); ?> &bull; Protected Backup Manager (Read-Only Website Sync)
    </footer>
  </div>

  <script>
    (function () {
      "use strict";

      // Password show/hide toggle buttons
      document.querySelectorAll(".toggle-pw-btn").forEach(function (btn) {
        btn.addEventListener("click", function () {
          var targetId = btn.getAttribute("data-target");
          var input = targetId ? document.getElementById(targetId) : null;
          if (!input) return;
          var showing = input.type === "text";
          input.type = showing ? "password" : "text";
          btn.textContent = showing ? "Show" : "Hide";
        });
      });

      var form = document.getElementById("backupUploadForm");
      if (!form) return;

      var fileInput = document.getElementById("backupFileInput");
      var dropZone = document.getElementById("dropZone");
      var browseBtn = document.getElementById("browseFileBtn");
      var selectedFileBox = document.getElementById("selectedFileBox");
      var selectedFileName = document.getElementById("selectedFileName");
      var selectedFileSize = document.getElementById("selectedFileSize");
      var clearFileBtn = document.getElementById("clearFileBtn");
      var uploadBtn = document.getElementById("uploadSubmitBtn");
      var progressBox = document.getElementById("uploadProgressBox");
      var progressLabel = document.getElementById("uploadProgressLabel");
      var progressPercent = document.getElementById("uploadProgressPercent");
      var progressBar = document.getElementById("uploadProgressBar");
      var errorBox = document.getElementById("uploadErrorBox");
      var errorText = document.getElementById("uploadErrorText");
      var successBox = document.getElementById("uploadSuccessBox");
      var successTitle = document.getElementById("uploadSuccessTitle");
      var successSub = document.getElementById("uploadSuccessSub");
      var redirectNote = document.getElementById("uploadRedirectNote");
      var csrfInput = document.getElementById("csrfTokenInput");

      var clearCacheBtn = document.getElementById("clearCacheBtn");
      var refreshDataAdminBtn = document.getElementById("refreshDataAdminBtn");
      var cacheActionBanner = document.getElementById("cacheActionBanner");
      var cacheActionText = document.getElementById("cacheActionText");
      var cacheVersionVal = document.getElementById("cacheVersionVal");
      var cacheUpdatedAtVal = document.getElementById("cacheUpdatedAtVal");
      var backupStatsGrid = document.getElementById("backupStatsGrid");
      var noBackupAlert = document.getElementById("noBackupAlert");
      var statUpdatedAt = document.getElementById("statUpdatedAt");
      var statFileSize = document.getElementById("statFileSize");
      var statMembersPeriods = document.getElementById("statMembersPeriods");
      var statExpensesMeals = document.getElementById("statExpensesMeals");

      var MAX_BYTES = <?php echo (int) MAX_BACKUP_UPLOAD_BYTES; ?>;
      var selectedFile = null;
      var isUploading = false;
      var isCacheActionBusy = false;

      function formatSize(bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1048576) return (bytes / 1024).toFixed(1) + " KB";
        return (bytes / 1048576).toFixed(2) + " MB";
      }

      function formatReasonLabel(reason) {
        if (reason === "backup_upload") return "Backup Uploaded";
        if (reason === "manual_clear") return "Manual Cache Clear";
        return "Initial";
      }

      function showCacheBanner(type, msg) {
        if (!cacheActionBanner || !cacheActionText) return;
        cacheActionBanner.classList.remove("hidden", "error", "warning", "info", "success");
        cacheActionBanner.classList.add(type === "error" ? "error" : "info");
        if (type === "success") {
          cacheActionBanner.style.background = "#e9f7ee";
          cacheActionBanner.style.borderColor = "#a8dfb9";
          cacheActionBanner.style.color = "#1b6b33";
        } else {
          cacheActionBanner.style.background = "";
          cacheActionBanner.style.borderColor = "";
          cacheActionBanner.style.color = "";
        }
        cacheActionText.textContent = msg;
      }

      function updateCacheInfoDom(info) {
        if (!info || typeof info !== "object") return;
        if (cacheVersionVal && info.version) {
          cacheVersionVal.textContent = "v" + String(info.version);
        }
        if (cacheUpdatedAtVal && info.updatedAt) {
          cacheUpdatedAtVal.textContent = String(info.updatedAt) + " (" + formatReasonLabel(info.reason) + ")";
        }
      }

      function updateBackupStatsDom(info) {
        if (!backupStatsGrid || !noBackupAlert) return;
        if (!info || typeof info !== "object") {
          backupStatsGrid.classList.add("hidden");
          noBackupAlert.classList.remove("hidden");
          return;
        }
        backupStatsGrid.classList.remove("hidden");
        noBackupAlert.classList.add("hidden");
        if (statUpdatedAt) statUpdatedAt.textContent = info.updatedAt || "--";
        if (statFileSize) statFileSize.textContent = formatSize(Number(info.sizeBytes || 0));
        if (statMembersPeriods) statMembersPeriods.textContent = String(info.members || 0) + " / " + String(info.periods || 0);
        if (statExpensesMeals) statExpensesMeals.textContent = String(info.expenses || 0) + " / " + String(info.meals || 0);
      }

      function runCacheAction(actionName, busyLabel) {
        if (isCacheActionBusy || isUploading) return;
        isCacheActionBusy = true;
        if (clearCacheBtn) clearCacheBtn.disabled = true;
        if (refreshDataAdminBtn) refreshDataAdminBtn.disabled = true;
        showCacheBanner("info", busyLabel);

        var body = new FormData();
        body.append("csrf_token", csrfInput.value);
        body.append("action", actionName);

        var url = "cache.php?v=" + Date.now() + "_" + Math.random().toString(36).slice(2, 8);
        fetch(url, {
          method: "POST",
          body: body,
          cache: "no-store",
          credentials: "same-origin",
          headers: {
            "X-CSRF-Token": csrfInput.value,
            Accept: "application/json",
            "Cache-Control": "no-cache"
          }
        })
          .then(function (resp) {
            return resp.text().then(function (txt) {
              var parsed = null;
              try {
                parsed = JSON.parse(txt);
              } catch (_e) {
                parsed = null;
              }
              return { status: resp.status, ok: resp.ok, parsed: parsed };
            });
          })
          .then(function (result) {
            if (result.parsed && result.parsed.cacheInfo) {
              updateCacheInfoDom(result.parsed.cacheInfo);
            }
            if (result.parsed && Object.prototype.hasOwnProperty.call(result.parsed, "backupInfo")) {
              updateBackupStatsDom(result.parsed.backupInfo);
            }

            if (result.ok && result.parsed && result.parsed.success === true) {
              showCacheBanner("success", result.parsed.message || "Action completed successfully.");
            } else {
              var errMessage = (result.parsed && result.parsed.message)
                ? result.parsed.message
                : "Server returned an unexpected response (HTTP " + result.status + "). Please reload and try again.";
              showCacheBanner("error", errMessage);
            }
          })
          .catch(function () {
            showCacheBanner("error", "Network error while contacting server. Please check your connection and try again.");
          })
          .finally(function () {
            isCacheActionBusy = false;
            if (clearCacheBtn) clearCacheBtn.disabled = false;
            if (refreshDataAdminBtn) refreshDataAdminBtn.disabled = false;
          });
      }

      if (clearCacheBtn) {
        clearCacheBtn.addEventListener("click", function () {
          runCacheAction("clear_cache", "Clearing website cache and updating cache version...");
        });
      }

      if (refreshDataAdminBtn) {
        refreshDataAdminBtn.addEventListener("click", function () {
          runCacheAction("refresh_data", "Bypassing cache and loading latest MesserHisab_Backup.json info...");
        });
      }

      function showError(msg) {
        errorText.textContent = msg;
        errorBox.classList.remove("hidden");
        successBox.classList.add("hidden");
      }

      function hideMessages() {
        errorBox.classList.add("hidden");
        successBox.classList.add("hidden");
      }

      function setSelectedFile(file) {
        hideMessages();
        if (!file) {
          selectedFile = null;
          fileInput.value = "";
          selectedFileBox.classList.add("hidden");
          uploadBtn.disabled = true;
          return;
        }

        if (!file.name.toLowerCase().endsWith(".json")) {
          setSelectedFile(null);
          showError("Invalid file type. Please select a valid .json backup file.");
          return;
        }

        if (file.size <= 0) {
          setSelectedFile(null);
          showError("The selected JSON file is empty.");
          return;
        }

        if (file.size > MAX_BYTES) {
          setSelectedFile(null);
          showError("File exceeds the 10 MB maximum upload size.");
          return;
        }

        selectedFile = file;
        selectedFileName.textContent = file.name;
        selectedFileSize.textContent = formatSize(file.size) + " • Will be saved as MesserHisab_Backup.json";
        selectedFileBox.classList.remove("hidden");
        uploadBtn.disabled = false;
      }

      browseBtn.addEventListener("click", function (e) {
        e.stopPropagation();
        if (!isUploading) fileInput.click();
      });

      dropZone.addEventListener("click", function () {
        if (!isUploading) fileInput.click();
      });

      dropZone.addEventListener("keydown", function (e) {
        if ((e.key === "Enter" || e.key === " ") && !isUploading) {
          e.preventDefault();
          fileInput.click();
        }
      });

      fileInput.addEventListener("change", function () {
        if (fileInput.files && fileInput.files.length > 0) {
          setSelectedFile(fileInput.files[0]);
        }
      });

      clearFileBtn.addEventListener("click", function () {
        if (!isUploading) setSelectedFile(null);
      });

      ["dragenter", "dragover"].forEach(function (evtName) {
        dropZone.addEventListener(evtName, function (e) {
          e.preventDefault();
          e.stopPropagation();
          if (!isUploading) dropZone.classList.add("drag-over");
        });
      });

      ["dragleave", "drop"].forEach(function (evtName) {
        dropZone.addEventListener(evtName, function (e) {
          e.preventDefault();
          e.stopPropagation();
          dropZone.classList.remove("drag-over");
        });
      });

      dropZone.addEventListener("drop", function (e) {
        if (isUploading) return;
        var files = e.dataTransfer ? e.dataTransfer.files : null;
        if (files && files.length > 0) {
          setSelectedFile(files[0]);
        }
      });

      form.addEventListener("submit", function (e) {
        e.preventDefault();
        if (isUploading) return;
        if (!selectedFile) {
          showError("Please select a JSON backup file before uploading.");
          return;
        }

        hideMessages();
        isUploading = true;
        uploadBtn.disabled = true;
        clearFileBtn.disabled = true;
        if (clearCacheBtn) clearCacheBtn.disabled = true;
        if (refreshDataAdminBtn) refreshDataAdminBtn.disabled = true;
        progressBox.classList.remove("hidden");
        progressLabel.textContent = "Uploading JSON backup...";
        progressPercent.textContent = "0%";
        progressBar.style.width = "0%";

        var formData = new FormData();
        formData.append("csrf_token", csrfInput.value);
        formData.append("backup_file", selectedFile, selectedFile.name);

        var xhr = new XMLHttpRequest();
        xhr.open("POST", "upload.php?v=" + Date.now(), true);
        xhr.withCredentials = true;
        xhr.setRequestHeader("X-CSRF-Token", csrfInput.value);
        xhr.setRequestHeader("Cache-Control", "no-cache");
        xhr.timeout = 60000;

        xhr.upload.onprogress = function (evt) {
          if (evt.lengthComputable && evt.total > 0) {
            var pct = Math.min(95, Math.round((evt.loaded / evt.total) * 100));
            progressBar.style.width = pct + "%";
            progressPercent.textContent = pct + "%";
            if (pct >= 95) {
              progressLabel.textContent = "Validating JSON & updating MesserHisab_Backup.json...";
            }
          }
        };

        xhr.onload = function () {
          var parsed = null;
          try {
            parsed = JSON.parse(xhr.responseText);
          } catch (_err) {
            parsed = null;
          }

          if (xhr.status >= 200 && xhr.status < 300 && parsed && parsed.success === true) {
            progressBar.style.width = "100%";
            progressPercent.textContent = "100%";
            progressLabel.textContent = "Completed";

            if (parsed.backupInfo) {
              updateBackupStatsDom(parsed.backupInfo);
            }
            if (parsed.cacheInfo) {
              updateCacheInfoDom(parsed.cacheInfo);
            }

            successTitle.textContent = parsed.titleBn || "ব্যাকআপ সফলভাবে আপডেট হয়েছে!";
            successSub.textContent = parsed.subtitleBn || "আপনার Website-এর তথ্য এখন সর্বশেষ Backup অনুযায়ী আপডেট হয়েছে।";
            successBox.classList.remove("hidden");

            var baseTarget = parsed.redirectUrl || "../";
            var verSuffix = (parsed.cacheInfo && parsed.cacheInfo.version)
              ? encodeURIComponent(String(parsed.cacheInfo.version))
              : String(Date.now());
            var sep = baseTarget.indexOf("?") === -1 ? "?" : "&";
            var targetUrl = baseTarget + sep + "v=" + verSuffix;
            redirectNote.textContent = "Redirecting to website in 2 seconds...";
            setTimeout(function () {
              window.location.href = targetUrl;
            }, 2000);
          } else {
            isUploading = false;
            uploadBtn.disabled = false;
            clearFileBtn.disabled = false;
            if (clearCacheBtn) clearCacheBtn.disabled = false;
            if (refreshDataAdminBtn) refreshDataAdminBtn.disabled = false;
            progressBox.classList.add("hidden");
            var errMsg = (parsed && parsed.message)
              ? parsed.message
              : "Upload failed (HTTP " + xhr.status + "). Please try again.";
            showError(errMsg);
          }
        };

        xhr.onerror = function () {
          isUploading = false;
          uploadBtn.disabled = false;
          clearFileBtn.disabled = false;
          if (clearCacheBtn) clearCacheBtn.disabled = false;
          if (refreshDataAdminBtn) refreshDataAdminBtn.disabled = false;
          progressBox.classList.add("hidden");
          showError("Network error while uploading backup. Please check your connection and try again.");
        };

        xhr.ontimeout = function () {
          isUploading = false;
          uploadBtn.disabled = false;
          clearFileBtn.disabled = false;
          if (clearCacheBtn) clearCacheBtn.disabled = false;
          if (refreshDataAdminBtn) refreshDataAdminBtn.disabled = false;
          progressBox.classList.add("hidden");
          showError("Upload timed out. Please try again.");
        };

        xhr.send(formData);
      });

      // Data Source Mode (Live API vs Static JSON) & API_DATA_ENDPOINT Configuration
      var radioLive = document.getElementById("dataSourceRadioLive");
      var radioStatic = document.getElementById("dataSourceRadioStatic");
      var optionCardLive = document.getElementById("optionCardLive");
      var optionCardStatic = document.getElementById("optionCardStatic");
      var dataSourceModeBadge = document.getElementById("dataSourceModeBadge");
      var saveDataSourceModeBtn = document.getElementById("saveDataSourceModeBtn");
      var dataSourceModeBanner = document.getElementById("dataSourceModeBanner");
      var dataSourceModeBannerText = document.getElementById("dataSourceModeBannerText");

      var apiDataEndpointInput = document.getElementById("apiDataEndpointInput");
      var saveApiEndpointBtn = document.getElementById("saveApiEndpointBtn");
      var testApiEndpointBtn = document.getElementById("testApiEndpointBtn");
      var apiEndpointBanner = document.getElementById("apiEndpointBanner");
      var apiEndpointBannerText = document.getElementById("apiEndpointBannerText");
      var isDataSourceBusy = false;

      function showBanner(boxEl, textEl, type, msg) {
        if (!boxEl || !textEl) return;
        boxEl.classList.remove("hidden", "error", "warning", "info", "success");
        boxEl.classList.add(type === "error" ? "error" : (type === "success" ? "success" : "info"));
        textEl.textContent = msg;
      }

      function syncDataSourceCards(mode) {
        var isLive = mode === "live";
        if (optionCardLive) optionCardLive.classList.toggle("selected", isLive);
        if (optionCardStatic) optionCardStatic.classList.toggle("selected", !isLive);
      }

      function syncDataSourceBadge(mode) {
        if (!dataSourceModeBadge) return;
        var isLive = mode === "live";
        dataSourceModeBadge.classList.remove("live", "static");
        dataSourceModeBadge.classList.add(isLive ? "live" : "static");
        dataSourceModeBadge.textContent = isLive ? "Live Data (API)" : "Static Data (JSON)";
      }

      if (radioLive) {
        radioLive.addEventListener("change", function () {
          if (radioLive.checked) syncDataSourceCards("live");
        });
      }

      if (radioStatic) {
        radioStatic.addEventListener("change", function () {
          if (radioStatic.checked) syncDataSourceCards("static");
        });
      }

      function postDataSourceAction(formPairs, bannerBox, bannerText, busyMsg, onSuccess) {
        if (isDataSourceBusy) return;
        isDataSourceBusy = true;
        if (saveDataSourceModeBtn) saveDataSourceModeBtn.disabled = true;
        if (saveApiEndpointBtn) saveApiEndpointBtn.disabled = true;
        if (testApiEndpointBtn) testApiEndpointBtn.disabled = true;
        showBanner(bannerBox, bannerText, "info", busyMsg);

        var body = new FormData();
        body.append("csrf_token", csrfInput.value);
        for (var i = 0; i < formPairs.length; i++) {
          body.append(formPairs[i][0], formPairs[i][1]);
        }

        fetch("data-source.php?v=" + Date.now() + "_" + Math.random().toString(36).slice(2, 8), {
          method: "POST",
          body: body,
          cache: "no-store",
          credentials: "same-origin",
          headers: {
            "X-CSRF-Token": csrfInput.value,
            Accept: "application/json",
            "Cache-Control": "no-cache"
          }
        })
          .then(function (resp) {
            return resp.text().then(function (txt) {
              var parsed = null;
              try {
                parsed = JSON.parse(txt);
              } catch (_e) {
                parsed = null;
              }
              return { status: resp.status, ok: resp.ok, parsed: parsed };
            });
          })
          .then(function (res) {
            if (res.ok && res.parsed && res.parsed.success === true) {
              if (res.parsed.cacheInfo) {
                updateCacheInfoDom(res.parsed.cacheInfo);
              }
              if (onSuccess) onSuccess(res.parsed);
              showBanner(bannerBox, bannerText, "success", res.parsed.message || "সফলভাবে সংরক্ষিত হয়েছে।");
            } else {
              var errMsg = (res.parsed && res.parsed.message)
                ? res.parsed.message
                : "সার্ভার ত্রুটি (HTTP " + res.status + ")। অনুগ্রহ করে আবার চেষ্টা করুন।";
              showBanner(bannerBox, bannerText, "error", errMsg);
            }
          })
          .catch(function () {
            showBanner(bannerBox, bannerText, "error", "নেটওয়ার্ক ত্রুটি হয়েছে। আবার চেষ্টা করুন।");
          })
          .finally(function () {
            isDataSourceBusy = false;
            if (saveDataSourceModeBtn) saveDataSourceModeBtn.disabled = false;
            if (saveApiEndpointBtn) saveApiEndpointBtn.disabled = false;
            if (testApiEndpointBtn) testApiEndpointBtn.disabled = false;
          });
      }

      if (saveDataSourceModeBtn) {
        saveDataSourceModeBtn.addEventListener("click", function () {
          var selectedMode = (radioLive && radioLive.checked) ? "live" : "static";
          postDataSourceAction(
            [
              ["action", "save_mode"],
              ["mode", selectedMode]
            ],
            dataSourceModeBanner,
            dataSourceModeBannerText,
            "ডেটা সোর্স সংরক্ষণ করা হচ্ছে...",
            function (parsed) {
              var cfg = parsed.dataSourceConfig || {};
              var savedMode = cfg.mode === "live" ? "live" : "static";
              if (radioLive) radioLive.checked = savedMode === "live";
              if (radioStatic) radioStatic.checked = savedMode !== "live";
              syncDataSourceCards(savedMode);
              syncDataSourceBadge(savedMode);
            }
          );
        });
      }

      if (saveApiEndpointBtn && apiDataEndpointInput) {
        saveApiEndpointBtn.addEventListener("click", function () {
          var rawUrl = (apiDataEndpointInput.value || "").trim();
          if (!rawUrl || (!rawUrl.startsWith("https://") && !rawUrl.startsWith("http://"))) {
            showBanner(
              apiEndpointBanner,
              apiEndpointBannerText,
              "error",
              "অনুগ্রহ করে বৈধ https:// বা http:// API_DATA_ENDPOINT URL লিখুন।"
            );
            return;
          }
          postDataSourceAction(
            [
              ["action", "save_endpoint"],
              ["api_data_endpoint", rawUrl]
            ],
            apiEndpointBanner,
            apiEndpointBannerText,
            "API_DATA_ENDPOINT URL সংরক্ষণ করা হচ্ছে...",
            function (parsed) {
              var cfg = parsed.dataSourceConfig || {};
              if (cfg.apiDataEndpoint && apiDataEndpointInput) {
                apiDataEndpointInput.value = String(cfg.apiDataEndpoint);
              }
            }
          );
        });
      }

      if (testApiEndpointBtn && apiDataEndpointInput) {
        testApiEndpointBtn.addEventListener("click", function () {
          if (isDataSourceBusy) return;
          var rawUrl = (apiDataEndpointInput.value || "").trim();
          var parsedUrl;
          try {
            parsedUrl = new URL(rawUrl);
          } catch (_e) {
            parsedUrl = null;
          }
          if (!parsedUrl || (parsedUrl.protocol !== "https:" && parsedUrl.protocol !== "http:")) {
            showBanner(
              apiEndpointBanner,
              apiEndpointBannerText,
              "error",
              "সঠিক https:// বা http:// URL দিন।"
            );
            return;
          }

          isDataSourceBusy = true;
          if (saveDataSourceModeBtn) saveDataSourceModeBtn.disabled = true;
          if (saveApiEndpointBtn) saveApiEndpointBtn.disabled = true;
          testApiEndpointBtn.disabled = true;
          showBanner(apiEndpointBanner, apiEndpointBannerText, "info", "API Endpoint পরীক্ষা করা হচ্ছে...");

          var sep = rawUrl.indexOf("?") === -1 ? "?" : "&";
          var testUrl = rawUrl + sep + "_ts=" + Date.now() + "_" + Math.random().toString(36).slice(2, 7);

          fetch(testUrl, {
            method: "GET",
            cache: "no-store",
            headers: { Accept: "application/json" }
          })
            .then(function (resp) {
              return resp.text().then(function (txt) {
                var clean = txt.replace(/^\uFEFF/, "");
                var data = null;
                try {
                  data = JSON.parse(clean);
                } catch (_err) {
                  data = null;
                }
                return { status: resp.status, ok: resp.ok, data: data };
              });
            })
            .then(function (res) {
              var payload = (res.data && typeof res.data === "object" && res.data.data && typeof res.data.data === "object")
                ? res.data.data
                : res.data;
              if (
                res.ok &&
                payload &&
                payload.app === "MesserHisab" &&
                Array.isArray(payload.teamMembers) &&
                Array.isArray(payload.mealPeriods) &&
                Array.isArray(payload.marketExpenses) &&
                Array.isArray(payload.mealEntries)
              ) {
                showBanner(
                  apiEndpointBanner,
                  apiEndpointBannerText,
                  "success",
                  "Endpoint সফলভাবে কাজ করছে! (" +
                    payload.teamMembers.length + " Members, " +
                    payload.mealPeriods.length + " Periods, " +
                    payload.marketExpenses.length + " Expenses, " +
                    payload.mealEntries.length + " Meal Sessions)"
                );
              } else if (!res.ok) {
                showBanner(
                  apiEndpointBanner,
                  apiEndpointBannerText,
                  "error",
                  "API Endpoint HTTP " + res.status + " ত্রুটি দিয়েছে।"
                );
              } else {
                showBanner(
                  apiEndpointBanner,
                  apiEndpointBannerText,
                  "error",
                  "Endpoint থেকে বৈধ MesserHisab JSON ডেটা পাওয়া যায়নি।"
                );
              }
            })
            .catch(function () {
              showBanner(
                apiEndpointBanner,
                apiEndpointBannerText,
                "error",
                "API Endpoint-এ সংযোগ করা যায়নি (নেটওয়ার্ক বা CORS সমস্যা হতে পারে)।"
              );
            })
            .finally(function () {
              isDataSourceBusy = false;
              if (saveDataSourceModeBtn) saveDataSourceModeBtn.disabled = false;
              if (saveApiEndpointBtn) saveApiEndpointBtn.disabled = false;
              testApiEndpointBtn.disabled = false;
            });
        });
      }
    })();
  </script>
</body>
</html>
