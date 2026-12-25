# Family Safety

Transparent, consensual family safety app. English UI. Created by Ruhan.

## Consent rules
- Visible app icon, pause sharing or uninstall anytime.
- Location is shared only after the person using the phone turns sharing ON and grants Android location permission.
- Photos are shared only when the person picks them in the system photo picker. No gallery-wide access. Remove any photo anytime to revoke it from the shared album list.
- No call, message, typing, screen, or automatic photo access. No hiding.

## Features (v1.0)
- Live location (own position, updates while sharing is ON)
- Place alert: save Home place, arrival/departure notification on this phone
- SOS: share current location by message/app, or call emergency contact
- Battery status, Safe check-in
- Shared photo album (user-selected photos only)
- Optional family server URL: when set, the app posts location/check-in/SOS JSON to `<server>/api/update.php` and can fetch family members from `<server>/api/members.php?family_code=...`. See `server/` for a small PHP+MySQL backend following the InfinityFree pattern. Without a server the app runs in local/demo mode on this phone.

## Server setup (optional)
1. Create free PHP/MySQL hosting (for example InfinityFree).
2. Create a MySQL database, import `server/install.sql`.
3. Copy `server/config.example.php` to `server/config.php` on the host and fill database values (never commit real passwords).
4. Upload `server/api/` + `config.php`, then enter the site URL + same family code in the app on both phones. Both people must agree to share.

## Build
GitHub Actions builds `family-safety-debug-apk` on push to main.
