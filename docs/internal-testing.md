# Internal testing 发布手册 / Internal Testing Runbook

## 中文

LibreBridge 走 Google Play Internal testing 分发（最多 100 名受邀测试者），不走正式公开发布：免 Health apps 宣言、免 12 人连续 14 天封闭测试，更新更快，也绕开 sideload 的 Advanced Protection 拦截。真要开放公开下载时再转 Production，届时补 Health apps / Health Connect 宣言与 Data Safety 表单（口径与 v0.4.13 一致：只写 WRITE_BLOOD_GLUCOSE、Canada-only、脱敏日志、Disconnect 边界、本地元数据清单）。

### 上传 AAB

1. 从 GitHub Release 下载签名 AAB：https://github.com/meokey/librebridge/releases/download/v0.4.13/librebridge-v0.4.13.aab （APK 同 release，供 sideload 测试）。
2. Play Console → LibreBridge → Testing → Internal testing → Create new release，上传该 AAB。包名 `io.github.meokey.librebridge` 与签名密钥一经上线不得更换，否则 Health Connect 会当成新应用、数据重复。
3. 填写 release notes（中英各一句即可），Save → Review release → Start rollout to Internal testing。

### 测试者邀请

1. Internal testing → Testers 页签，建一个 email list，加入测试者邮箱（Weiwei 的 Google 账号邮箱、Bill 自己的）。
2. 把 opt-in 链接发给测试者；测试者在自己手机上打开链接、接受邀请后，即可在 Play Store 搜到/更新 LibreBridge。
3. 发布国家/地区只勾加拿大（Canada-only：只连 api-ca.libreview.io，不跟随 region 重定向）。

### App access 审核备注（可直接粘贴）

LibreBridge is Canada-only (connects solely to api-ca.libreview.io; no region-redirect following). It is write-only to Health Connect (WRITE_BLOOD_GLUCOSE) and never reads health data. Reviewer path without an Abbott account: open the app, agree to the consent screen, grant the Health Connect blood-glucose write permission, go to Optional, tap the version label 7 times to open the developer menu, use Write mock data / Delete mock data to verify Health Connect writes, then turn the mock toggle off to resume real collection. A de-identified sample LibreView CSV is in the public repository at docs/sample-libreview.csv (https://github.com/meokey/librebridge/blob/main/docs/sample-libreview.csv): confirm the owner name as 'Sample User' first (the identity gate only writes when the CSV name matches), then import it on the Health Connect tab to verify CSV import (12 sample readings). Privacy policy: https://meokey.github.io/librebridge/privacy-policy.html — Contact: appcarecentral@gmail.com. Not affiliated with Abbott.

### Weiwei 手机首装预期

1. 从 Play internal track 安装（或 sideload APK 走 Play Store force-stop 清缓存仪式）。
2. 同意页 → 授予 Health Connect 血糖写入权限 → Health Connect 页确认主人姓名（Weiwei 本人姓名，与 Abbott 账号拼写一致；本地只存 SHA-256 hash 与脱敏标签）。
3. LibreLinkUp 页用专用 follower 账号登录：先在官方 LibreLinkUp app 注册并接受佩戴者邀请、确认能看到数据、**在官方 app 登出**，再在 LibreBridge 登录——一账号一消费者，官方 app 与 LibreBridge 不要同时用同一 follower 账号；Bill 手机上同一 patient 的轮询 toggle 已关，避免双轮询。
4. 首轮预期日志：`ok patient=W***I … points≈142 written≈142 conn=…`（written 与 points 大致相等）；去 Health Connect Today 核对读数出现。
5. 历史补全：LibreView 导出 CSV，在 Health Connect 页导入；与轮询重叠部分靠确定性 ID（`libre3:<epoch>`）自动去重，不会重复。
6. 若首轮 written=0：看 log 是 mock-mode（dev 菜单 mock toggle 未关）、patient-unconfirmed（主人姓名与 patient 姓名 hash 不一致）还是 no-hc-permission，按 log 行处置。

### App content 口径（Internal 也照此填，Production 直接沿用）

- **商店素材**：`docs/store-assets/` — icon-512.png（512×512）、feature-graphic-1024x500.png、三张 1152×2048 真机截图（姓名/coverage/last-checked 已涂黑）。
- **Play App Signing**：首次上传时开启（默认即开）；upload keystore（alias `librebridge`）+ 密码线下备份在 Bill 密码管理器，不进 Git。包名与签名定死不换。
- **versionCode**：每版递增（v0.4.13 = 22）；同 versionCode 重传会被 Play 拒绝，改代码必升版。
- **Health apps 宣言**（Production 时）：类别选 Medical → Diseases and Conditions Management（糖尿病数据同步）；声明非医疗器械、不诊断/治疗/预防、无实时警报；外部硬件为 FreeStyle Libre 传感器（经 LibreLinkUp follower 或 LibreView CSV 读取，非蓝牙直连）。
- **Health Connect 权限说明**：仅 `WRITE_BLOOD_GLUCOSE` 只写同步——把用户授权的 follower/CSV 血糖读数写入本机 Health Connect；从不读取 Health Connect 数据；mock 测试记录（`mock:` 前缀）可由 app 内删除。
- **Data Safety 逐项**：
  - 收集数据：否（开发者无服务器，不收集/不接收任何用户数据）。
  - 分享数据：否（读数仅 Abbott 云 ↔ 本机 ↔ Health Connect，开发者不经手）。
  - 传输加密：是（全程 HTTPS）。
  - 数据删除：用户可 Disconnect 清凭据、清 app 数据/卸载清本地元数据、在 Health Connect 设置撤销权限并删记录；app 内无建号，无账号删除流程。
  - 邮箱/密码：仅发往 Abbott 登录（api-ca.libreview.io），密码不保存，token+邮箱 Keystore 加密存本机——Data Safety 中如被问及第三方传输，按「用户主动连接的外部服务」如实填。
  - 广告/分析 SDK：无。
- **隐私政策 URL**（全小写）：https://meokey.github.io/librebridge/privacy-policy.html
- **Data Safety 删除项选 No**：app 无自有服务器、数据不收集到开发者侧，无需向开发者申请删除（更不能选「90 天自动删除」——本地元数据与 HC 记录留到用户删除）。自助删除说明页 https://meokey.github.io/librebridge/delete-data.html 供用户参考，不填入表单。

## English

LibreBridge ships through Google Play Internal testing (up to 100 invited testers), not a public production release: no Health apps declaration, no 12-tester/14-day closed test, faster updates, and no Advanced Protection sideload block. Move to Production only if public download is ever wanted; the Health apps / Health Connect declaration and Data Safety form then apply, aligned with v0.4.13 behaviour (write-only WRITE_BLOOD_GLUCOSE, Canada-only, masked logs, Disconnect scope, local-metadata inventory).

### Upload the AAB

1. Download the signed AAB from the GitHub release: https://github.com/meokey/librebridge/releases/download/v0.4.13/librebridge-v0.4.13.aab (the APK in the same release is for sideload testing).
2. Play Console → LibreBridge → Testing → Internal testing → Create new release, upload the AAB. The package name `io.github.meokey.librebridge` and signing key must never change after first upload, or Health Connect treats it as a new writer and records duplicate.
3. Add short release notes, Save → Review release → Start rollout to Internal testing.

### Tester invites

1. Internal testing → Testers tab: create an email list with the testers' Google account addresses (Weiwei's, Bill's).
2. Send testers the opt-in link; after accepting on their own phone they can install/update LibreBridge from the Play Store.
3. Set release countries/regions to Canada only (Canada-only: api-ca.libreview.io solely, no region-redirect following).

### App access review notes (paste-ready)

LibreBridge is Canada-only (connects solely to api-ca.libreview.io; no region-redirect following). It is write-only to Health Connect (WRITE_BLOOD_GLUCOSE) and never reads health data. Reviewer path without an Abbott account: open the app, agree to the consent screen, grant the Health Connect blood-glucose write permission, go to Optional, tap the version label 7 times to open the developer menu, use Write mock data / Delete mock data to verify Health Connect writes, then turn the mock toggle off to resume real collection. A de-identified sample LibreView CSV is in the public repository at docs/sample-libreview.csv (https://github.com/meokey/librebridge/blob/main/docs/sample-libreview.csv): confirm the owner name as 'Sample User' first (the identity gate only writes when the CSV name matches), then import it on the Health Connect tab to verify CSV import (12 sample readings). Privacy policy: https://meokey.github.io/librebridge/privacy-policy.html — Contact: appcarecentral@gmail.com. Not affiliated with Abbott.

### First install on Weiwei's phone: expectations

1. Install from the Play internal track (or sideload the APK via the Play Store force-stop/clear-cache ritual).
2. Consent screen → grant Health Connect blood-glucose write permission → confirm the owner name on the Health Connect tab (Weiwei's own name, spelled as in the Abbott account; only a SHA-256 hash and masked label are stored).
3. Sign in on the LibreLinkUp tab with the dedicated follower account: first register and accept the wearer's invite in the official LibreLinkUp app, confirm data is visible, **log out of the official app**, then sign in via LibreBridge — one consumer per account; never use the same follower account in both apps at once. The same patient's polling toggle is already off on Bill's phone to avoid double polling.
4. Expected first-round log: `ok patient=W***I … points≈142 written≈142 conn=…` (written roughly equals points); verify readings appear in Health Connect Today.
5. Backfill history with a LibreView CSV export imported on the Health Connect tab; overlap with polling dedupes automatically via deterministic IDs (`libre3:<epoch>`).
6. If the first round writes 0, read the log line: mock-mode (dev mock toggle still on), patient-unconfirmed (owner-name hash does not match the patient), or no-hc-permission — act on that line.

### App content answers (fill the same for Internal; reuse for Production)

- **Store assets**: `docs/store-assets/` — icon-512.png (512×512), feature-graphic-1024x500.png, three 1152×2048 real-device screenshots (names/coverage/last-checked redacted).
- **Play App Signing**: enable at first upload (the default); keep the upload keystore (alias `librebridge`) and its password backed up offline in Bill's password manager, never in Git. Package name and signing key are fixed forever.
- **versionCode**: increments every release (v0.4.13 = 22); Play rejects re-uploads of the same versionCode, so any code change ships as a new version.
- **Health apps declaration** (at Production): Medical → Diseases and Conditions Management (diabetes data sync); declare not a medical device, no diagnosis/treatment/prevention, no real-time alarms; external hardware is the FreeStyle Libre sensor, read via a LibreLinkUp follower account or LibreView CSV, never direct Bluetooth.
- **Health Connect permission rationale**: `WRITE_BLOOD_GLUCOSE` write-only sync — writes the user's authorized follower/CSV glucose readings into on-device Health Connect; never reads Health Connect data; mock test records (`mock:` prefix) are deletable in-app.
- **Data Safety, item by item**:
  - Data collected: No (no developer server; the developer collects/receives nothing).
  - Data shared: No (readings move Abbott cloud ↔ device ↔ Health Connect only).
  - Encrypted in transit: Yes (HTTPS throughout).
  - Data deletion: Disconnect wipes credentials; clear app data / uninstall wipes local metadata; revoke and delete records in Health Connect settings; no in-app account exists, so no account-deletion flow.
  - Email/password: sent only to Abbott for sign-in (api-ca.libreview.io); password never saved; token + email stored Keystore-encrypted on-device — if asked about third-party transfer, answer truthfully as a user-initiated external service connection.
  - Ads/analytics SDKs: none.
- **Privacy policy URL** (all lowercase): https://meokey.github.io/librebridge/privacy-policy.html
- **Data Safety deletion: answer No**: no developer server and nothing is collected developer-side, so there is no deletion request to make (and never "auto-deleted within 90 days" — local metadata and Health Connect records stay until the user deletes them). The self-service page https://meokey.github.io/librebridge/delete-data.html is for users; do not enter it in the form.
