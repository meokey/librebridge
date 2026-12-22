# LibreBridge — Google Play Console Configuration Summary

Verified reference of every Google Play Console setting, declaration, permission, and decision rationale configured for **`meokey/librebridge`** (`v0.4.13`, `versionCode 22`) on the **Internal testing** track.

* **Document date:** 2026-12-21
* **Distribution status:** Internal testing — Active
* **Scope:** Strictly reflects verified session configuration facts (no unverified assumptions).

---

## 1. Overview & Release Status

| Field | Value | Notes / Rationale |
| :--- | :--- | :--- |
| **App name** | `LibreBridge: Glucose Sync` | Temporary Play Console label while unreviewed: `io.github.meokey.librebridge (unreviewed)`. |
| **Package name** | `io.github.meokey.librebridge` | All lowercase. **Permanent once set** — changing it causes Health Connect to treat updates as a new writer and duplicate records. |
| **Version** | `v0.4.13` (`versionCode 22`) | Current active release on Internal testing. |
| **SDK compatibility** | `API 26+` (`minSdk 26`), `targetSdk 37` | `18,505` supported Android devices. |
| **Track & status** | **Internal testing — Active** | Live on `2026-12-21`. |
| **Opt-in URL** | `https://play.google.com/apps/internaltest/4698677064828607979` | Tester list: `LibreBridge Internal Testers` (`2` testers). |
| **Artifact (AAB)** | `https://github.com/meokey/librebridge/releases/download/v0.4.13/librebridge-v0.4.13.aab` | SHA-256: `8c88ddca…3fc` (truncated in source notes). |
| **Source repository** | `https://github.com/meokey/librebridge` | MIT License. |
| **Developer contact email** | `appcarecentral@gmail.com` | Used across Privacy Policy, IARC rating, and Store Listing contact details. |

### Bundle Optimization Metrics

| Metric | Value |
| :--- | :--- |
| **Shrinking / optimization mode** | R8 Full Mode |
| **Optimized** | `93%` |
| **Obfuscated** | `94%` |
| **Shrunk** | `94%` |
| **Uncompressed DEX size** | `807 KB` |
| **Memory page size support** | **Supports 16 KB memory page size** |

### Distribution Strategy & Rationale

* **Internal testing first:** Supports up to 100 invited testers, avoids the 12-tester / 14-day closed testing requirement and heavy public medical-app review overhead, and fits initial distribution primarily to family (Weiwei).
* **Canada-only API scope (`api-ca.libreview.io`):** Multi-region endpoints have not yet been tested with real accounts.

---

## 2. Policy & App Content Declarations

### Summary Table

| Declaration | Selected Option / Value | Rationale |
| :--- | :--- | :--- |
| **Privacy Policy URL** | `https://meokey.github.io/librebridge/privacy-policy.html` | All-lowercase GitHub Pages URL that renders properly as HTML. **Do NOT use** the `github.com/.../raw/...` link, which renders as raw HTML source code / plain text and risks rejection. Contains zero `"Draft"` text and covers: medical device disclaimer, Abbott non-affiliation, Canada-only scope, masked log / hashed ID accuracy, Disconnect scope + clear-storage/uninstall path, and `appcarecentral@gmail.com`. |
| **Sign in details** *(formerly App access)* | **Yes** | Live sync requires signing into an external Abbott LibreLinkUp follower account in Canada. LibreBridge has no developer-operated accounts. See reviewer instructions below. |
| **Content ratings (IARC)** | Email: `appcarecentral@gmail.com` · Category: **All Other App Types** · Terms accepted · All items: **No** | Results in **Everyone / 3+** rating. |
| **Target audience and content** | **18 and over** only · *"Restrict users determined to be minors"*: **unchecked** (optional) · Store appeal to children: **No** | Avoids Families Policy and child-directed compliance overhead. |
| **Advertising ID** | **No** | No ads SDK, no analytics SDK, and no `AD_ID` permission in the bundle. |
| **Government apps** | **No** | Not affiliated with or operated by any government entity. |
| **Financial features** | **My app doesn't provide any financial features** | App performs glucose data sync only. |
| **Health features** *(Health apps declaration)* | **Medical → Diseases and conditions management** | Closest truthful match for blood glucose / CGM data management. **Production caveat:** moving to Production on a personal account may trigger a medical-device certification prompt (**No, not a regulated medical device**) or Organization account review. |

### Sign in Details — Reviewer / Tester Instructions

Kept **under 500 characters** and structured to clearly separate **two independent testing paths** so reviewers do not confuse them:

Final filed text (466 characters, under the 500 limit; includes the owner-name step, without which the identity gate greys out CSV import):

```text
No own accounts. Live sync needs a Canada LibreLinkUp follower account (api-ca.libreview.io). Without one: accept consent, grant Health Connect write permission, set owner name to Sample User, then (1) open Optional tab, tap version 7 times for the test menu, enable mock mode (labelled on Health Connect tab), and write/delete sample readings; (2) import our sample LibreView CSV:
https://github.com/meokey/librebridge/raw/refs/heads/main/docs/sample-libreview.csv
```

### Data Safety Declaration

| Question | Selected Option | Rationale |
| :--- | :--- | :--- |
| **Collect or share required user data?** | **Yes** | Login email/password leave the device over HTTPS to `api-ca.libreview.io`. Under Google Play's definition, transmitting data off-device counts as *collecting* even with no developer-operated server. |
| **Encrypted in transit?** | **Yes** | HTTPS only. |
| **Account creation** | **My app does not allow users to create an account** | Users cannot register accounts inside LibreBridge. |
| **External account login** | **Yes → Other** | External Abbott LibreLinkUp follower account invited by a FreeStyle Libre wearer in Canada. |
| **Data deletion request** | **No** | No developer server and no developer-side copy exists, so a deletion request to the developer has no object; not "automatically deleted within 90 days" either (local metadata persists until Disconnect / clear app data / uninstall, Health Connect records until deleted in Health Connect). Self-service instructions: `https://meokey.github.io/librebridge/delete-data.html` — reference page only, **not** entered in the Data Safety form. |
| **Additional badges** *(Independent security review / UPI Payments verified)* | **Skipped** | Not applicable to this release. |

#### Data Types Declared

| Data Type | Declared? | Handling | Ephemerally? | Required or Optional? | Purpose(s) | Rationale |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Personal info → Email address** | **Yes** | **Collected only** *(NOT Shared)* | **No** | **Users can choose** | App functionality, Account management | User-initiated authentication transfer to Abbott is exempt from third-party *sharing*, keeping the store listing free of misleading *"may share with third parties"* wording. Stored encrypted locally until Disconnect. CSV/mock modes work without login. |
| **Health and fitness → Health info** | **Yes** | **Collected only** *(NOT Shared)* | **Yes** | **Users can choose** | App functionality | Conservative, accurate selection given `WRITE_BLOOD_GLUCOSE`. Transfer into on-device Health Connect is user-authorized (not third-party sharing). Glucose values are handled in memory only and never persisted on disk; only stats metadata is retained. |
| **Personal info → Name** | **No** | — | — | — | — | Only a SHA-256 hash and masked string are kept on-device. |
| **Personal info → User IDs** | **No** | — | — | — | — | `patientId` is received only and stored as a hash. |

#### Verified Store Listing Data Safety Preview

* `No data shared with third parties`
* `Data collected: Email address` (Health info is declared ephemeral, so it is filed in the form but not shown on the store listing preview — its absence there is expected, not an omission)
* `Data is encrypted in transit`

---

## 3. Store Listing & Metadata

| Setting | Selected Option / Value | Rationale |
| :--- | :--- | :--- |
| **App or game** | **App** | Utility / health data sync app. |
| **Category** | **Health & Fitness** | Better fit than *Medical* for a non-medical-device sync utility. |
| **Tags** | **Health & fitness** *(optional: Activity tracker)* | Skip *Dieting*, *Meditation*, *Sleep*, *Weight loss*, *Workout*, and *Yoga* — unrelated to CGM sync. |
| **Contact email** | `appcarecentral@gmail.com` | Public developer support email. |
| **Contact phone** | **Blank** | Omitted for personal privacy. |
| **Contact website** | `https://github.com/meokey/librebridge` | Public source repository and documentation home. |
| **AI asset declaration** | **Don't label assets** *(if programmatic / UI screenshots)* | Select **Label assets** only for any specific AI-generated graphic, if one is used. |
| **Store listing experiment (A/B test)** | **Skipped** | Designed for high-traffic apps needing roughly `32,689` install clicks. |
| **App strings translation (auto-translate via Gemini)** | **Turned off / Skipped** | Repository already maintains audited 1:1 EN/ZH `strings.xml`. Auto-translation risks altering medical or privacy disclaimers. |

---

## 4. Permissions Verification (8 Permissions in AAB)

All **8** permissions present in the `v0.4.13` AAB were verified (the app manifest itself declares only `INTERNET` and `WRITE_BLOOD_GLUCOSE`; the rest merge in from WorkManager/AndroidX or are Play-injected). Notably, the app requests **zero `READ_*` health permissions**.

| \# | Permission | Category | Purpose / Why Present |
| :---: | :--- | :--- | :--- |
| 1 | `android.permission.health.WRITE_BLOOD_GLUCOSE` | Health Connect | Core write-only blood glucose sync into Health Connect (no read permissions). |
| 2 | `android.permission.INTERNET` | Network | Optional HTTPS sync with Abbott Canada API (`api-ca.libreview.io`). |
| 3 | `android.permission.ACCESS_NETWORK_STATE` | Background / WorkManager | Standard WorkManager connectivity constraint checks. |
| 4 | `android.permission.FOREGROUND_SERVICE` | Background / WorkManager | Standard WorkManager background sync execution support. |
| 5 | `android.permission.RECEIVE_BOOT_COMPLETED` | Background / WorkManager | Standard WorkManager rescheduling after device reboot. |
| 6 | `android.permission.WAKE_LOCK` | Background / WorkManager | Standard WorkManager reliable background task completion. |
| 7 | `com.android.vending.CHECK_LICENSE` | Play-injected | Added automatically by Google Play during distribution processing. |
| 8 | `io.github.meokey.librebridge.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | AndroidX / WorkManager | Added automatically by AndroidX / WorkManager for internal non-exported receivers. |

---

## 5. Advanced Settings

| Setting | Selected Option | Rationale |
| :--- | :--- | :--- |
| **Managed Google Play** | **Turn off** | Used only for enterprise MDM / private organization app distribution. |
| **Inline Installs** | **Unchecked / Skip** | LibreBridge does not integrate the Play Inline Install API. |
| **App optimization** | **Turn on** | Standard safe default. LibreBridge already enables R8 Full Mode (`807 KB` uncompressed DEX), so turning this off would also be harmless. |

---

## 6. Release Notes Template (`<en-US>` / `<zh-CN>`)

Finalized `v0.4.13` text as filed:

```xml
<en-US>
First internal testing build (v0.4.13).
- Canada-only LibreLinkUp follower sync to Health Connect (write-only)
- Manual LibreView CSV import
- Per-patient polling toggle and owner-name identity gate
- Anonymized in-app log for troubleshooting
- Aligned privacy policy, medical device disclaimer, and AES-256 Keystore encryption
</en-US>
<zh-CN>
首个内部测试版本（v0.4.13）。
- 支持加拿大区 LibreLinkUp 关注者只写同步至 Health Connect
- 支持手动导入 LibreView CSV
- 每位病人独立轮询开关与机主姓名身份闸
- 脱敏应用内日志便于排查
- 对齐隐私政策、医疗器械免责声明与 AES-256 Keystore 加密
</zh-CN>
```

---

## 7. Production Upgrade Notes (Future Reference)

Checklist if LibreBridge is ever promoted beyond **Internal testing** to **Production**:

* \[ \] **Organization account evaluation:** Review Google Play's Organization account requirement for *Health / Medical* apps before submitting for public review.
* \[ \] **Medical-device certification prompt:** Expect Play Console to ask for medical-device certification status (**No, not a regulated medical device**).
* \[ \] **Closed testing requirement (personal accounts):** Personal developer accounts must run a closed test with **12 testers opted in for 14 consecutive days** before qualifying for Production access.
* \[ \] **PR & documentation alignment:** Confirm repository README, privacy policy, and region disclosures match the exact production scope (especially if expanding beyond `api-ca.libreview.io`).
* \[ \] **Upload keystore backup:** Keep the upload keystore and its credentials **backed up offline permanently** — losing it prevents updating the permanent `io.github.meokey.librebridge` listing.