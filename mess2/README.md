# মেসের হিসাব V2 (Messer Hisab) — Read-Only Website (Manual JSON Upload)

A responsive, read-only web dashboard for the **মেসের হিসাব V2** Android application, designed specifically for **standard free PHP + Apache hosting** with **zero database, zero MySQL, zero Firebase, and zero external dependencies**.

---

## Project Structure

```text
mess2/
├── index.html                  # Existing responsive read-only website UI
├── style.css                   # Existing website stylesheet (preserved)
├── script.js                   # Loads MesserHisab_Backup.json with cache prevention
├── admin/
│   ├── index.php               # Password-protected Admin Login & Backup Manager UI
│   ├── upload.php              # Hardened JSON upload validator & atomic file replacer
│   └── logout.php              # CSRF-protected session logout handler
├── config.php                  # Server-side admin auth & upload config (protected by .htaccess)
├── MesserHisab_Backup.json     # Single fixed live JSON backup file (replaced on each upload)
├── .htaccess                   # Apache access protection & JSON no-cache rules
└── README.md                   # Deployment & hosting guide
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
   - Open `https://sou121ma.thsite.top/mess2/admin`.
   - Log in.
   - Drag & drop (or click **Browse File**) to select the JSON backup exported from **মেসের হিসাব V2**.
   - Click **Upload Backup**.
   - PHP validates the JSON, replaces `MesserHisab_Backup.json` atomically (never creating duplicate files), shows the Bengali confirmation message, and redirects automatically to the homepage after 2 seconds.

---

## Hosting Compatibility & Troubleshooting

- **Required:** Standard Apache + PHP 8.0+ with PHP sessions and file uploads enabled (`file_uploads = On`).
- **Not required:** No MySQL, no PDO, no Composer, no Node.js, no external APIs, no outbound database ports.
- **Directory write permissions:** If `/admin` displays a folder permission warning, open your hosting File Manager, right-click the `mess2` folder → **Permissions / CHMOD** → ensure PHP has write permission (`755`).
- **Old data showing in browser:** `script.js` fetches `MesserHisab_Backup.json?_ts=<timestamp>` with `cache: "no-store"` and `.htaccess` sets `Cache-Control: no-store` on `MesserHisab_Backup.json`, so refreshed pages always load the latest uploaded backup.
- **Forgot Admin Password:** Delete `mess2/.admin_credentials.php` from your hosting File Manager (or update `$ADMIN_PASSWORD_HASH` in `config.php`), then revisit `/mess2/admin` to set a new password.
