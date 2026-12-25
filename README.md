# Family Safety

Transparent, consensual family safety app. English UI. Created by Ruhan.

## Consent rules
- Visible app icon, pause sharing or uninstall anytime.
- Location is shared only after the person using the phone turns sharing ON and grants Android location permission.
- Photos are shared only when the person picks them, or turns Auto gallery share ON (default OFF) and grants photo permission; then only new photos auto-add to the shared album, with visible status, pause/revoke anytime, and remove auto-shared anytime. Removing a photo also deletes its server copy.
- Live screen share starts only when the person taps Start and approves Android's MediaProjection dialog every session. Persistent notification + floating Stop while active; pausing sharing stops it. Never auto-starts, never hidden.
- No call, message, typing, or covert access. No hiding.

## Features (v1.2)
- Live location (own position, updates while sharing is ON)
- Place alert: save Home place, arrival/departure notification on this phone
- SOS: share current location by message/app, or call emergency contact
- Battery status, Safe check-in
- Shared photo album (user-selected photos) + **photo sync**: shared/auto-shared photos upload to the family server (resized to max 1280px JPEG); the second phone downloads them with "Sync photos with family" (same server URL + family code).
- Auto gallery share (opt-in toggle, default OFF, new photos only, auto-uploads to family server when configured)
- Live screen share session (per-session Android consent, visible Stop)
- **Watch Live (remote viewer)**: the sharer uploads throttled JPEG frames (~540px wide, quality 55, about 2 fps) to `<server>/api/frame.php`; the second phone taps **Watch Live** and polls for the newest frame every 0.7s. Only the latest frame is stored; stopping clears it, and frames older than 10s show as "no live screen".
- Family server: app posts location/check-in/SOS to `<server>/api/update.php`, fetches members from `<server>/api/members.php`, frames via `<server>/api/frame.php`, photos via `<server>/api/photo.php`. See `server/` for a small PHP+MySQL backend following the InfinityFree pattern. Without a server the app runs in local/demo mode on this phone (Watch Live and photo sync need the server).

## Live view limits (honest)
- About **2 frames per second**, usually **1–3 seconds behind** real time (frame upload + 0.7s viewer polling + free-host latency). It is a slideshow-like live view, not smooth video; WebRTC would be smoother but needs signaling/TURN infrastructure.
- Data use roughly 30–80 KB per frame → about **4–10 MB per minute** on each phone while sharing/watching. Use Wi-Fi for long sessions.
- Both phones need internet, the same family server URL, and the same family code. The sharer must start each session manually.

## Server setup
1. Create free PHP/MySQL hosting (for example InfinityFree).
2. Create a MySQL database, import `server/install.sql` (frame/photo endpoints also auto-create their tables).
3. Copy `server/config.example.php` to `server/config.php` on the host and fill database values (never commit real passwords).
4. Upload `server/api/` (update.php, members.php, frame.php, photo.php) + `config.php`, then enter the site URL + same family code in the app on both phones. Both people must agree to share.

## Build
GitHub Actions builds `family-safety-debug-apk` on push to main.


## Live View (main feature, v1.3)
- Quality selector Low 360p / Medium 540p / High 720p; adaptive frame rate/resolution auto-lowers on slow upload and rises when it improves (never above the selected quality).
- Auto-reconnect with backoff on both sharer and viewer; latency/fps/data/resolution shown live.
- Fullscreen viewer with pinch zoom + drag; screen stays on while watching.
- Battery Saver pause (toggle, default ON): pauses frame sending in Battery Saver or at ≤15% not charging, resumes automatically.
- Consent unchanged: tap Start + Android dialog every session, persistent notification, floating Stop.
- Honest limit: free frame relay, roughly 1-3s behind, not smooth video; High 720p uses the most data.
