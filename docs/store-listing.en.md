Title: LibreBridge: Glucose Sync
Short description: Write-only FreeStyle Libre to Health Connect bridge. No ads or tracking.

Important: LibreBridge is not a medical device and does not diagnose, treat, cure, or prevent any medical condition. It does not provide real-time alarms, dosing recommendations, or clinical guidance. Always consult a qualified healthcare professional for medical advice, diagnosis, or treatment, and continue using your official FreeStyle Libre app and blood glucose meter as directed by your doctor.

LibreBridge fills one narrow gap: the official FreeStyle Libre app does not sync readings to Android Health Connect. LibreBridge copies your blood glucose readings into Health Connect on your own phone, write-only, with least privilege and no developer server in between.

HOW IT WORKS
• LibreLinkUp Follower Sync (Canada only): Sign in once using a dedicated LibreLinkUp follower account invited by the wearer (connects directly to Abbott's Canadian endpoint, api-ca.libreview.io). Choose a background check interval of 15, 30, or 60 minutes. Each shared patient has a polling toggle; paused patients stay listed but are not fetched.
• LibreView CSV Import: Backfill older history or fill gaps manually using the Android system file picker. Only the single file you choose is read in memory and never kept on disk.
• Automatic Deduplication: Both sources share deterministic record IDs, so overlapping syncs and CSV imports update existing Health Connect entries instead of duplicating them.
• Owner-Name Confirmation Gate: Confirm the phone owner's first and last name once (stored only as a one-way SHA-256 hash and masked label) so another person's shared readings are never accidentally written into your Health Connect profile.

PRIVACY & MINIMAL PERMISSIONS
• Write-only health access: Declares only WRITE_BLOOD_GLUCOSE. LibreBridge cannot read any data from Health Connect.
• No developer server, ads, or analytics: Readings move directly into Health Connect on your device and are never stored by LibreBridge or sent to the developer. Locally it keeps only the keystore-encrypted session token and email, the owner-name hash and masked label, sync/coverage statistics, and anonymized logs (only masked names/emails and hashed identifiers, never glucose values).
• Strong local security: Passwords are never saved. Only the session token and email are stored locally, encrypted with an AES-256-GCM key in the Android Keystore, with cloud backups disabled.
• Full user control: Tap Disconnect anytime to wipe local credentials and stop syncing (owner-name hash, statistics, and logs remain until you clear app data or uninstall), or revoke access and delete records inside Android Settings → Health Connect.

REQUIREMENTS
• An external FreeStyle Libre 3 / LibreLinkUp follower account (Canada region for live sync) or a LibreView CSV export file.
• Android Health Connect available on your device.
• Internet permission is used solely for optional HTTPS follower sync from Abbott's cloud.

TRADEMARK & NON-AFFILIATION NOTICE
LibreBridge is an independent open-source utility (MIT License) and is not affiliated with, endorsed by, or sponsored by Abbott. FreeStyle Libre, LibreLinkUp, and LibreView are trademarks of Abbott.

Privacy Policy: https://meokey.github.io/librebridge/privacy-policy.html
Support / Contact: appcarecentral@gmail.com
