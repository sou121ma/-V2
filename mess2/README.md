# মেসের হিসাব V2 (Messer Hisab) — Read-Only Website (Aiven MySQL + PHP)

A responsive, read-only web dashboard for the **মেসের হিসাব V2 (APK 2.1)** Android application.  
Both the Android app and this website connect independently to the **same Aiven MySQL database** over TLS—with **zero Firebase, zero Google Sign-In, zero Node.js, and zero intermediate API server**.

```text
Android App (APK 2.1) ──(Direct TLS)──► Aiven MySQL (`app_backups`) ──(PDO + TLS)──► get-backup.php ──► Responsive Website
```

---

## Folder Structure

```text
mess2/
├── index.html       # Responsive read-only UI (desktop, tablet, mobile)
├── style.css        # Original app-matching design system & responsive CSS
├── script.js        # Pure Vanilla JS (fetches get-backup.php, mirrors Android calculations)
├── config.php       # ONLY the 5 Aiven MySQL credentials (protected by .htaccess)
├── get-backup.php   # Read-only PDO endpoint fetching MesserHisab_Backup.json over TLS
├── .htaccess        # Apache access restrictions & security headers
├── database.sql     # Optional SQL schema + least-privilege user examples
└── README.md        # Setup & deployment guide
```

---

## Simple 5-Step Apache Deployment

1. **Upload `mess2.zip`** to your Apache hosting environment (e.g., `public_html/` or `/var/www/html/`).
2. **Extract `mess2.zip`** — it extracts cleanly into a single `mess2/` folder.
3. **Open `mess2/config.php`** and enter your **five Aiven MySQL details**:
   ```php
   $db_host = "your-mysql-service.aivencloud.com";
   $db_port = "12345";
   $db_name = "defaultdb";
   $db_user = "your_username";
   $db_pass = "your_password";
   ```
4. **(Recommended for strict TLS verification):** Download `ca.pem` from your **Aiven Console → MySQL Overview → CA Certificate** and upload it into the same `mess2/` folder (`mess2/ca.pem`). `get-backup.php` detects `ca.pem` automatically and enables strict server certificate verification (`PDO::MYSQL_ATTR_SSL_VERIFY_SERVER_CERT => true`).
5. **Open the website in your browser** (e.g., `https://yourdomain.com/mess2/`).

---

## Database Table (`app_backups`)

The Android app automatically runs `CREATE TABLE IF NOT EXISTS app_backups (...)` on its first connection when permissions allow. You can also import `database.sql` directly into your Aiven MySQL database beforehand:

- Fixed primary key: `id = 1`
- Fixed backup filename: `MesserHisab_Backup.json`
- Single active record maintained via `INSERT ... ON DUPLICATE KEY UPDATE` (never creates duplicate backup rows)

### Recommended Restricted Database Users

For best security, create two separate MySQL users on your Aiven database (see examples in `database.sql`):
- **Website user (`config.php`)**: `SELECT` privilege only on `app_backups`.
- **Android app user (Database Configuration screen)**: `SELECT, INSERT, UPDATE` on `app_backups` (plus `CREATE` on the database if you want automatic table creation).

---

## Android App Setup (মেসের হিসাব V2 — APK 2.1)

1. Open **মেসের হিসাব V2** and tap **Update to Web** on the Dashboard (or **Settings → Aiven MySQL Database Sync**).
2. Enter the **five Aiven MySQL details**:
   - **Database Name**
   - **Host Name**
   - **Port**
   - **Username**
   - **Password**
   *(Optional: expand **Aiven CA Certificate** to import or paste your Aiven `ca.pem` for strict CA verification.)*
3. Tap **Test Database Connection** to verify TLS connectivity.
4. Tap **Save Configuration** (or **Update Configuration** when editing later).
5. Tap **Update to Web** anytime to generate `MesserHisab_Backup.json` and update the single record in Aiven MySQL.

---

## Requirements & Troubleshooting

- **Server requirements:** Apache HTTP Server with `mod_headers`, PHP 8.0+ with `pdo_mysql` and OpenSSL enabled, HTTPS enabled for visitors.
- **"No backup available."** — Database connection succeeded, but no backup has been uploaded from the Android app yet. Tap **Update to Web** in the Android app, then click **Refresh Data** on the website.
- **"Database connection failed."** — Verify the 5 credentials in `config.php`, confirm your Apache host's outbound firewall allows the Aiven MySQL port, and verify `pdo_mysql` is enabled in PHP. Detailed errors are logged privately to the server's PHP error log and are never shown to website visitors.
