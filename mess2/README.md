# মেসের হিসাব (Messer Hisab) — PHP & MySQL Read-Only Web Dashboard

A responsive, read-only web dashboard for the **মেসের হিসাব (Messer Hisab) v2.0.0** Android application, powered by **Apache + PHP 8+ + MySQL / MariaDB** with zero Firebase or third-party framework dependencies.

---

## Folder Structure

```text
mess2/
├── index.html               # Read-only responsive dashboard UI
├── css/
│   └── style.css            # Existing Navy & Soft Blue responsive stylesheet
├── js/
│   └── script.js            # Vanilla JS client fetching php/get-backup.php
├── php/
│   ├── config.php           # Server-side MySQL PDO & API token configuration
│   ├── upload.php           # POST endpoint for authenticated Android backup uploads
│   ├── get-backup.php       # GET endpoint serving the latest JSON backup to visitors
│   └── test-connection.php  # Authenticated PHP-to-MySQL health check endpoint
├── .htaccess                # Apache hardening (blocks config.php, database.sql, dotfiles)
├── database.sql             # MySQL/MariaDB schema (single fixed backup row)
└── README.md
```

---

## 1. Hosting Requirements

- **Web Server:** Apache HTTP Server with `mod_rewrite`, `mod_headers`, and `.htaccess` (`AllowOverride All`) enabled
- **PHP:** PHP **8.0+** with `pdo`, `pdo_mysql`, and `json` extensions enabled
- **Database:** MySQL **8.0+** or MariaDB **10.3+** (`utf8mb4` support)
- **SSL/TLS:** Valid **HTTPS** certificate (required by the Android app for secure uploads)

---

## 2. Database Installation

1. Create a MySQL database (e.g., `messer_hisab`) with charset `utf8mb4` and collation `utf8mb4_unicode_ci`.
2. Create a dedicated MySQL user with `SELECT`, `INSERT`, and `UPDATE` privileges on that database.
3. Import `database.sql`:
   - **phpMyAdmin:** Select your database → click **Import** → choose `database.sql` → click **Go**.
   - **MySQL CLI:**
     ```bash
     mysql -u your_mysql_username -p messer_hisab < database.sql
     ```

This creates the `app_backups` table constrained to a single active backup row (`id = 1`, `backup_filename = 'MesserHisab_Backup.json'`).

---

## 3. Server Configuration (`php/config.php`)

Edit `php/config.php` on your server (or provide the matching Apache `SetEnv` environment variables):

```php
define('DB_HOST', getenv('MESS_DB_HOST') ?: '127.0.0.1');
define('DB_PORT', getenv('MESS_DB_PORT') ?: '3306');
define('DB_NAME', getenv('MESS_DB_NAME') ?: 'messer_hisab');
define('DB_USER', getenv('MESS_DB_USER') ?: 'your_mysql_username');
define('DB_PASS', getenv('MESS_DB_PASS') ?: 'your_mysql_password');

// Set a strong random secret token (32+ characters)
define('API_UPLOAD_TOKEN', getenv('MESS_API_TOKEN') ?: 'YOUR_STRONG_SECRET_TOKEN_HERE');

// Recommended in production when served over HTTPS:
define('REQUIRE_HTTPS_FOR_API', true);
```

Generate a strong token on Linux/macOS:
```bash
openssl rand -hex 32
```

> **Security Note:** Direct web requests to `php/config.php`, `database.sql`, and `README.md` are blocked by `.htaccess` and guarded inside PHP. Never commit real database passwords or tokens to a public repository.

---

## 4. Deployment on Apache

1. Extract `mess2.zip` and upload the `mess2/` folder to your web root (e.g., `public_html/mess2/`).
2. Confirm `.htaccess` was uploaded (enable "Show Hidden Files" in cPanel File Manager / FTP).
3. Update `php/config.php` with your MySQL credentials and `API_UPLOAD_TOKEN`.
4. Open `https://yourdomain.com/mess2/` in a browser. Before the first Android upload, it will cleanly display **"No backup available."**

---

## 5. PHP API Endpoints

| Endpoint | Method | Auth Required | Purpose |
| :--- | :--- | :--- | :--- |
| `php/test-connection.php` | `GET` / `POST` | `Authorization: Bearer <token>` or `X-API-Token` | Verifies API token, MySQL connectivity, and `app_backups` table readiness |
| `php/upload.php` | `POST` | `Authorization: Bearer <token>` or `X-API-Token` | Validates `MesserHisab_Backup.json` payload and inserts/replaces row `id = 1` |
| `php/get-backup.php` | `GET` | Public (Read-Only) | Returns the latest stored JSON backup for the web dashboard |

Example upload success response from `php/upload.php`:
```json
{
  "success": true,
  "message": "Backup uploaded successfully",
  "filename": "MesserHisab_Backup.json",
  "updatedAt": "2026-12-10 12:30:00"
}
```

---

## 6. Connecting the Android App (মেসের হিসাব v2.0.0)

1. Open **মেসের হিসাব** on your Android device.
2. Tap **Update to Web** on the Dashboard (or open **Settings → Web Server Sync → Configure**).
3. Fill in:
   - **PHP API / Server URL:** `https://yourdomain.com/mess2/php`
   - **API Upload Token:** The exact `API_UPLOAD_TOKEN` configured in `php/config.php`
   - **Database Host, Port, Name, Username, Password:** Stored encrypted locally on the device for reference (never sent in HTTP requests or logs)
4. Tap **Test Connection** to verify PHP + MySQL connectivity.
5. Tap **Save & Upload** (or **Save Config**). Subsequent taps on **Update to Web** immediately generate `MesserHisab_Backup.json` and replace the active record in MySQL via HTTPS.
