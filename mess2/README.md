# মেসের হিসাব V2 (Messer Hisab) — Read-Only Website (Manual JSON Upload & Cache Management)

A responsive, read-only web dashboard for the **মেসের হিসাব V2** Android application, built with **HTML, CSS, Vanilla JavaScript, and PHP** for **standard free PHP + Apache hosting** — with **zero database, zero MySQL, zero Firebase, and zero external dependencies**.

---

## Project Structure

```text
mess2/
├── index.html                  # Existing responsive read-only website UI (versioned assets + no-cache meta)
├── style.css                   # Existing website stylesheet (preserved)
├── script.js                   # Hardened cache-busted JSON loader + exact Android financial calculations
├── backup-data.php             # Database-free PHP JSON delivery endpoint with strict no-cache headers
├── cache-version.json          # Cache version metadata updated automatically on upload or manual cache clear
├── admin/
│   ├── index.php               # Password-protected Admin Login, Backup Manager & Cache Management UI
│   ├── upload.php              # Hardened JSON upload validator, atomic replacer & auto cache-version bump
│   ├── cache.php               # Protected Admin endpoint for Clear Website Cache & Refresh Website Data
│   └── logout.php              # CSRF-protected session logout handler
├── config.php                  # Server-side admin auth, cache helpers & upload config (protected by .htaccess)
├── MesserHisab_Backup.json     # Single fixed live JSON backup file (replaced atomically on each upload)
├── .htaccess                   # Apache access protection & safe no-cache headers
└── README.md                   # Deployment & cache management guide
```

---

## Free PHP Hosting Deployment (Apache)

1. **Upload `mess2.zip`** to your hosting file manager (e.g., `htdocs/` or `public_html/`).
2. **Extract `mess2.zip`** — it extracts cleanly into a single `mess2/` folder (e.g., `https://sou121ma.thsite.top/mess2/`).
3. **Verify folder write permission:** Ensure the `mess2/` directory is writable by PHP (typically `755` on free Apache/cPanel/InfinityFree/thsite hosting; if your host requires group write, set `775`).
4. **Set your Admin Password (choose either option):**
   - **Option A — Browser First-Time Setup (Easiest):** Open `https://sou121ma.thsite.top/mess2/admin` in your browser, enter your desired admin username and password (minimum 8 characters), and submit. The password is stored as a secure `password_hash()` inside a protected hidden file (`.admin_credentials.php`) and first-time setup automatically locks afterward.
   - **Option B — Manual Hash in `config.php`:** Generate a bcrypt password hash (`password_hash('YourStrongPassword', PASSWORD_DEFAULT)`) and paste it into `$ADMIN_PASSWORD_HASH` in `mess2/config.php`. A configured hash in `config.php` always takes priority.
5. **Upload your latest backup:**
   - Open `https://sou121ma.thsite.top/mess2/admin` and log in.
   - Drag & drop (or click **Browse File**) to select any `.json` backup exported from **মেসের হিসাব V2**.
   - Click **Upload Backup**.
   - PHP validates the JSON, replaces `MesserHisab_Backup.json` atomically, updates `cache-version.json` automatically, displays the Bengali confirmation message, and redirects to the homepage with the fresh cache version.

---

## Website Cache Management & Stale-JSON Prevention

To prevent normal browsers or free-hosting caches from serving old cached JSON or stale `script.js` files:

- **PHP No-Cache JSON Delivery (`backup-data.php`):** Serves `MesserHisab_Backup.json` with strict `Cache-Control: no-store, no-cache, must-revalidate, max-age=0`, `Pragma: no-cache`, and `Expires: 0` headers plus `X-Cache-Version`. Falls back to cache-busted `MesserHisab_Backup.json?v=...` if PHP is unavailable.
- **Unique Cache-Busting Query Parameters:** Every fetch generates a fresh `?v=<cacheVersion>_<timestamp>_<random>` token with `cache: "no-store"` and `credentials: "same-origin"` (required on free PHP hosts that use session/security cookies).
- **Strict Response Validation:** Checks HTTP status, `Content-Type`, HTML/non-JSON responses, empty files, JSON syntax, and MesserHisab schema structure with distinct error messages for each failure case.
- **Admin Panel Cache Controls (`/mess2/admin`):**
  - **Clear Website Cache:** Updates `cache-version.json`, clears PHP stat/OPcache and any leftover temporary upload files without ever deleting `MesserHisab_Backup.json` or website source files.
  - **Refresh Website Data:** Bypasses browser/server cache to re-read and validate `MesserHisab_Backup.json` live on disk and updates the Admin Panel summary counters.

---

## Hosting Compatibility & Troubleshooting

- **Required:** Standard Apache + PHP 7.4 / 8.0+ with PHP sessions and file uploads enabled (`file_uploads = On`).
- **Not required:** No MySQL, no PDO, no Composer, no Node.js, no external APIs, no outbound database ports.
- **Directory write permissions:** If `/admin` displays a folder permission warning, open your hosting File Manager, right-click the `mess2` folder → **Permissions / CHMOD** → ensure PHP has write permission (`755`).
- **Already had an older `script.js` cached before this update?** After extracting the updated `mess2.zip`, `index.html` loads `script.js?v=20261210` and `style.css?v=20261210` so normal browsers immediately drop the older cached script on reload.
- **Forgot Admin Password:** Delete `mess2/.admin_credentials.php` from your hosting File Manager (or update `$ADMIN_PASSWORD_HASH` in `config.php`), then revisit `/mess2/admin` to set a new password.
