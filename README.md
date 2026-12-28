# LibreBridge

Bridge FreeStyle Libre glucose data into Android Health Connect — write-only,
least-privilege, no third-party cloud in between.

把 FreeStyle Libre 血糖数据写入 Android Health Connect——只写、最小权限、
不经第三方云中转。

> **Status / 状态**: v0.4.14 (log rotation: 7-day segment files, retention period in Optional default 1 year, copy last 48h + share log file user-visible in Optional, 7-day/full copy + clear in developer menu with clipboard size pre-check; round lines gain round-start/skipped/newestAgeMin and battery/network/standby/doze state on failure/recovery, duplicate summary line removed, ISO timestamps). v0.4.13 (round-log conn= unified to total shared-connection count on every line — ok/stats-only/paused/no-hc-permission — matching the summary line; docs sweep for internal publish: docs/internal-testing.md runbook). v0.4.12 (per-patient polling toggle in LibreLinkUp collection — default on; off pauses that patient: still listed, graph not fetched/written/counted, persisted by name hash; collection numbers refresh on tab return as well as onResume). v0.4.11 (removed unused Session.region field + misleading redirect comment — endpoint hard-coded api-ca, Canada-only; old session JSON still loads; privacy-page ZH log sentence aligned; strings disconnect-scope/metadata wording aligned with privacy page). v0.4.10 (log export header wording corrected: only masked names/emails and hashed identifiers, never credentials or glucose values). v0.4.9 (Gemini code-review fixes: streaming capped CSV read, synchronized log appends, R8 minify, WorkManager 2.12.0, explicit backup/data-extraction exclusion, Canada endpoint only (api-ca.libreview.io; no region-redirect following), CI builds the release AAB and checks this version line). v0.4.8 (multi-patient: every shared patient gated per name hash, only the owner match writes, others statistics-only; CSV name mismatch cannot be re-confirmed into writing). v0.4.7 (owner-name dialog fields labelled First/Last with explicit text/hint/background colours — programmatic dialog inputs rendered invisible on device; both imports greyed with reason until owner name confirmed; CI contrast gate scans every EditText for explicit colours). v0.4.6 (owner-name hash gate — only the hash of `<first> <last>` is stored, masked re-confirmation with no patient id shown; LibreLinkUp stats on the LibreLinkUp tab, name confirmation on the Health Connect tab, CSV 0-record/corrupted import greyed, Connect greyed on empty password + reset warning, Disconnect confirmation, mock banner on Health Connect tab). v0.4.5 (LibreView CSV import with preview + coverage stats on the Health Connect tab, LibreLinkUp collection stats, patient-identity gate — a new shared connection pauses writing until the user confirms the masked name is this phone owner's own data, dev mock/real toggle with LibreView-field mock, first+last-letter name mask, log scrub/error-code fixes). v0.4.4 (developer menu: one-tap copy of the full event log (actions + outcomes + rounds, environment header, kept in full until manually cleared, live-refreshing), anonymised — names as B***L C***N, patient id as hash tag, masked email, counts only, never glucose values; v0.1 legacy synthetic delete removed; consent + privacy copy states the app handles/moves readings but never stores them, designed with HIPAA privacy principles in mind — not a HIPAA certification). v0.4.3: connection-status observability (0-follower waiting state, dev round log). v0.4.1: UI polish (LibreLinkUp / Health Connect / Optional tabs, one-line tagline, version + dev-menu entry inside Optional, Internet-required stated before consent, pathway chain shows LibreBridge). v0.4.0: 3-tab main screen, mock readings in locale-native unit. v0.3.4: post-revoke zombie state fixed (Remove opens Health Connect settings instead of programmatic revoke). v0.3: Real LibreLinkUp follower connection (email+password once, token cached; password never saved), 15/30/60 min collection into Health Connect, main screen (Connect / Health Connect / Optional permissions), plain-language copy, adaptive icon. Consent gate with a full data-pathway
> explanation, beautified UI, and a hidden developer menu (tap the
> version label 7 times) that imports obviously-fake mock data
> (4 readings; 49.9/44.4/39.9 mmol/L in mmol/L locales,
> 888/777/666 mg/dL otherwise) through the same LibreView-CSV parse → map → write pipeline
> real LibreLinkUp data will use — so the app can be reviewed and
> tested without a LibreLinkUp account. INTERNET is declared from v0.3 (required to fetch readings; explained in-app). Health access stays write-only.
> The v0.1 test settled the architecture: the Muse Health Connect
> connector has no blood-glucose permission item, so this app is the
> Health Connect leg of a 2+3 design (see design doc).
>
> v0.2：同意门 + 完整数据通路说明、界面美化、隐藏开发者菜单（版本处
> 连点 7 次）导入一眼假 mock 数据（4 条；mmol/L 地区
> 49.9/44.4/39.9 mmol/L，其余 888/777/666 mg/dL），走与真实
> LibreView CSV 导入相同的解析 → 映射 → 写管线——无账号也可审核测试。
> v0.3 起声明 INTERNET（获取读数必需，app 内已说明）；健康权限仍只写。v0.1 实测已定
> 架构：Muse Health Connect 连接器无血糖权限项，本 app 是 2+3 设计
> 的 Health Connect 腿（见设计文档）。

Full design tree / 完整设计树：[docs/DESIGN.md](docs/DESIGN.md)

## Why / 为什么

The FreeStyle Libre 3 app does not sync to Health Connect and offers no
public API; history is available only through manual LibreView CSV export.
LibreBridge fills the Health Connect gap on the wearer's phone so glucose
sits next to the rest of their health data, and so an authorized family
agent can back up and analyze history without manual exports.

FreeStyle Libre 3 app 不同步 Health Connect，也没有公开 API；历史数据
只能靠手动导出 LibreView CSV。LibreBridge 在佩戴者手机上补上 Health
Connect 这一环，让血糖与其它健康数据并列，也让经授权的家人 agent 能
备份分析历史、不再依赖手动导出。

## Privacy / 隐私

- Health permission is exactly one: `android.permission.health.WRITE_BLOOD_GLUCOSE`.
  It cannot read any health data. / 健康权限只有一个：写血糖。读不了任何健康数据。
- Declares INTERNET (normal permission) to fetch follower readings from
  Abbott's cloud; readings go cloud → phone → Health Connect, nowhere
  else. Follower sign-in is keystore-encrypted on-device; password is never saved (token-only).
  / 声明 INTERNET 从雅培云获取读数；读数只走云→手机→Health Connect。
  登录信息 keystore 加密存本机；不保存密码（只存令牌）。
- Mock records are labelled as such (`manufacturer="LibreBridge"`,
  `model="mock"`, `mock:` id prefix), never attributed to a real sensor,
  and deletable without touching real records.
  / Mock 记录如实标注，绝不冒充真实传感器，删除不碰真实记录。
- Access can be revoked anytime in Health Connect settings, where
  records this app wrote can also be deleted.
  / 可随时在 Health Connect 设置里撤销授权并删除本 app 写过的记录。

## Test procedure / 测试步骤

1. Download the APK from [Releases](../../releases) and install it.
   Note: Advanced Protection (account-level, on any signed-in Google
   account) blocks sideloading; the Play internal-testing track is the
   long-term distribution path.
   从 Releases 下载 APK 安装。注意：Advanced Protection（任一登录
   账号的账号级注册）拦截侧载；长期分发走 Play internal 轨。
2. Open LibreBridge, read the data-pathway explanation, tap
   **I understand — continue**.
   打开 LibreBridge，读数据通路说明，点「我已了解，继续」。
3. In the Health Connect tab tap **Grant write permission** and
   approve (only "write blood glucose" is requested); the grant button
   then greys out and **Remove permission** lights up.
   在 Health Connect tab 点「授予写入权限」批准（只申请写血糖）；
   授予后按钮灰掉、「移除权限」亮起。
3b. In the LibreLinkUp tab enter the dedicated follower email+password,
   pick a frequency, tap **Connect**. Optional tab
   explains battery/background-data/mobile-data with a settings jump.
   在连接区填专用 follower 邮箱+密码、选频率、点「连接」。可选权限
   区说明电池/后台数据/移动数据并可跳设置。
4. Tap the version label 7 times to open the developer menu, then
   **Write mock readings** (the menu lists them first, both units).
   4 records, 15 minutes apart, newest about 15 minutes ago
   (49.9/44.4/39.9 mmol/L in mmol/L locales such as Canada,
   888/777/666 mg/dL otherwise) appear in Health Connect →
   Blood glucose, attributed to LibreBridge/mock; the app cannot
   read them back, check manually.
   版本处连点 7 次打开开发者菜单，点「导入 mock 数据」。Health
   Connect → 血糖 出现 4 条记录（间隔 15 分钟，最新约 15 分钟前；
   加拿大等 mmol/L 地区为 49.9/44.4/39.9 mmol/L，其余地区
   888/777/666 mg/dL），归属 LibreBridge/mock。
5. **Delete mock data** removes exactly those records; real records
   are never touched. / 「删除 mock 数据」精确删除这批记录，绝不碰
   真实记录。

## Build / 构建

Kotlin, single module, plain Views (three buttons do not justify Compose),
no DI/network libraries. `compileSdk`/`targetSdk` 37 (Android 17),
`minSdk` 26. AGP 9.5.3 (built-in Kotlin), Gradle 9.9.4, JDK 21.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Release signing is injected from CI secrets (or a local
`keystore.properties`, never committed). The package name
`io.github.meokey.librebridge` and the signing key must never change:
Health Connect treats a new package as a second writer and every record
would duplicate.

Kotlin 单模块、原生 Views（三个按钮不值得上 Compose）、无 DI/网络库。
compileSdk/targetSdk 37（Android 17），minSdk 26。发版签名由 CI secrets
注入。包名与签名密钥永不变更：换包名会被 Health Connect 视为第二个
写入者，记录全量重复。

## Roadmap / 路线图

- Current (v0.4.14): Canada-only LibreLinkUp follower sync
  (api-ca.libreview.io) + LibreView CSV import, owner-name gate,
  multi-patient gating with per-patient polling toggles,
  write-only Health Connect. A real shared connection was
  verified on device (statistics-only on a non-owner phone,
  nothing written). Play internal-testing materials are ready
  and awaiting upload.
  / 现状（v0.4.14）：仅加拿大区 LibreLinkUp follower 同步
  （api-ca.libreview.io）+ LibreView CSV 导入、机主姓名闸、
  多 patient 分别过闸+逐 patient 轮询开关、只写 Health
  Connect。真实共享连接已真机验证（非机主手机上只统计、
  不写入）。Play internal 材料齐备，待上传。
- Next: end-to-end real-data write on the wearer's phone via
  Play internal testing. Server-side archive polling (the "+3"
  leg) is a separate transitional piece, not part of this app.
  / 下一步：经 Play internal 在佩戴者手机上验证真实数据
  端到端写入。服务端归档轮询（「+3」腿）是独立的过渡件，
  不属于本 app。
- History: v0.1 synthetic prototype → v0.2 consent gate + dev
  mock → v0.3 real follower connection + scheduled collection →
  v0.4 tabs, CSV import, identity gate, multi-patient.
  / 沿革：v0.1 合成原型 → v0.2 同意门+dev mock → v0.3 真实
  follower 连接+定时采集 → v0.4 三 tab、CSV 导入、身份闸、
  多 patient。

## License / 许可

MIT. Not affiliated with Abbott; FreeStyle Libre is a trademark of Abbott.
MIT 许可。与 Abbott 无关联；FreeStyle Libre 为 Abbott 商标。

Official reference / 官方说明: Abbott, "What is the LibreLinkUp App?" — https://www.freestyle.abbott/en-ca/support/what-is-the-librelinkup-app.html
Abbott, "How LibreLinkUp App Works" — https://www.freestyle.abbott/en-ca/support/how-does-the-librelinkup-app-work.html

## Reviewer / tester path · 审核/测试路径

No LibreLinkUp account is needed to review the Health Connect write
path: Optional tab → tap the version label 7 times → developer menu →
write mock readings (obviously fake locale-native values, `mock:`
clientRecordIds, deletable from the same menu; real readings are held
to statistics-only while mock mode is on, with a highlighted banner on
the Health Connect tab — turn the dev toggle off to resume real
collection). The menu is intentionally reachable in release builds for
on-device testing and support logs (anonymised, one-tap copy).

无需 LibreLinkUp 账号即可审核 Health Connect 写入路径：Optional 页
→ 版本处连点 7 次 → 开发者菜单 → 写入 mock 数据（一眼假的本地单位
数值、`mock:` 前缀 id、同菜单可删；mock 模式下真实数据仅统计不
写入，Health Connect 页有高亮 banner 提示——关掉 dev toggle 即恢复
真实采集）。菜单在 release 包中有意保留，供真机测试与支持 log
（匿名化、一键复制）。
