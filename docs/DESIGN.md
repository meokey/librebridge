# LibreBridge design tree / 设计树

Decisions, alternatives considered, and why — dated. Status tags:
**[chosen]** / **[rejected]** / **[open]**.
决策、备选方案与理由，按日期记录。状态标记：**[已选]** / **[已否]** / **[待定]**。

## 1. Problem / 问题 (2026-12-18)

The FreeStyle Libre 3 app does not sync to Android Health Connect and
Abbott offers no public developer API; history is available only through
manual LibreView CSV export. Goals: (a) glucose visible in the wearer's
Health Connect next to their other health data; (b) an authorized family
member's Muse agent can obtain history anytime for backup and analysis,
without manual exports.

FreeStyle Libre 3 app 不同步 Android Health Connect，Abbott 也没有公开
开发者 API；历史只能手动导出 LibreView CSV。目标：(a) 血糖出现在佩戴者
的 Health Connect 里，与其它健康数据并列；(b) 经授权的家人 Muse agent
能随时取得历史做备份分析，不依赖手动导出。

## 2. Data source options / 数据源选项 (2026-12-18/19)

### 2a. Nightscout + nightscout-librelink-up uploader — [rejected] / [已否]

The uploader logs into LibreLinkUp as a follower and pushes readings to a
Nightscout instance. Nightscout (Node + MongoDB + public web service +
token surface) is far heavier than a backup/analysis need justifies.
Decision: borrow its LibreLinkUp access method, do not deploy the stack
(unless its dashboard/watch ecosystem is wanted later).

该 uploader 以 follower 身份登录 LibreLinkUp 并把读数推给 Nightscout。
Nightscout（Node + MongoDB + 公开 Web 服务 + token 面）远重于备份分析
所需。决定：借它的 LibreLinkUp 接入方法，不部署整套（除非日后想要它
的看板/手表生态）。

### 2b. Direct Bluetooth receiver (e.g. Juggluco) — [rejected] / [已否]

A third-party app can take over the sensor over Bluetooth and get
1-minute raw data, but it must replace the official Libre app as receiver
— alarm responsibility moves to third-party code. Not acceptable; the
official app stays receiver and alarm layer. 15-minute points are enough
for time-in-range, mean, GMI, and AGP.

第三方 app 可经蓝牙接管传感器拿到 1 分钟原始数据，但必须取代官方
Libre app 成为接收端——告警责任转移到第三方代码。不可接受；官方 app
保持接收与告警层。15 分钟点对 TIR、均值、GMI、AGP 已足够。

### 2c. LibreLinkUp follower channel — [chosen] / [已选]

- The wearer invites a **dedicated follower account** from the official
  Libre app (up to 20 followers; revocable; the follower never needs the
  wearer's primary password). This authorization layer is official.
  佩戴者在官方 app 邀请一个**专用 follower 账号**（最多 20 个、可撤销、
  不需要佩戴者主密码）。授权层是官方的。
- The programmatic client is **unofficial**: Abbott publishes no
  third-party API. Community tools call the same internal endpoints the
  LibreLinkUp app uses (regional host, e.g. `api-ca.libreview.io` for
  Canada) with app-impersonating headers. Consequences: it can break
  without notice (version floors have risen before; an encrypted v5
  interface exists), the EULA prohibits automated access (grey area for
  personal use with the wearer's consent), and there is no support.
  程序化客户端是**非官方**的：Abbott 没有第三方 API。社区工具调用
  LibreLinkUp app 自用的内部端点（区域主机，如加拿大
  `api-ca.libreview.io`），带冒充 app 的请求头。后果：可随时失效
  （版本下限涨过、加密 v5 接口已存在）、EULA 禁止自动化访问（佩戴者
  同意下的个人使用属灰区）、无官方支持。
- Limits: graph endpoint ≈ last **12 h** of readings; logbook ≈ **14 d**
  of events. Older history cannot come from polling — **LibreView CSV
  backfill once + quarterly/semiannual reconciliation** is mandatory, and
  also the fallback if the unofficial API dies. The 12 h overlap makes
  polling self-healing after outages shorter than ~12 h.
  限制：graph 端点约最近 **12 小时**读数；logbook 约 **14 天**事件。
  更早历史轮询拿不到——**LibreView CSV 一次回填 + 季度/半年对账**
  是必需的，也是非官方 API 失效时的兜底。12 小时重叠窗口使短于
  约 12 小时的中断可自愈。
- One programmatic consumer per follower account (simultaneous consumers
  trigger rejection/login invalidation). Cache login tokens; repeated
  logins trigger severe rate limiting (HTTP 476, IP lockout > 1 h).
  一个 follower 账号只给一个程序化消费者（并发消费会触发拒绝/登录
  失效）。缓存 token；反复登录触发严厉限流（HTTP 476、IP 锁定 >1 小时）。
- Values are mg/dL natively — store/write mg/dL, convert only for
  display (÷18.016 for mmol/L). Use `FactoryTimestamp` (UTC) as the
  absolute time to avoid DST/travel contamination.
  数值原生 mg/dL——存储/写入用 mg/dL，显示时才换算（÷18.016 得
  mmol/L）。以 `FactoryTimestamp`（UTC）为绝对时间，避免夏令时/旅行污染。

## 3. Route decision tree / 路线决策树 (2026-12-19)

| Route / 路线 | Shape / 形态 | Verdict / 裁定 |
|---|---|---|
| 1. Existing bridge app (GlucoDataHandler, HealthConnect-LibreLinkUp) 现成桥接 app | Zero development; follower credentials entrusted to third-party code. Source review found: no `clientRecordId` (watermark dedup duplicates after data clear), write-time instead of measurement-time `zoneOffset`, wrong device attribution; one writes only the current value and broke on regional timestamp formats. 零开发；凭据交给第三方代码。源码审查发现：无 clientRecordId（水位去重、清数据即重复）、zoneOffset 用写入时刻而非测量时刻、设备归属错误；另一款只写当前值且因区域时间格式损坏。 | **[rejected]** — credentials + data-quality flaws. **[已否]** |
| 2. Self-written Android app, write-only to Health Connect 自写 Android app，只写 Health Connect | Polls LibreLinkUp on the wearer's phone, writes glucose to Health Connect. Fills the Health Connect gap; credentials stay in family code + phone keystore. Depends on phone background execution and on whether the Muse Health Connect connector returns **raw samples** or only hourly aggregates. 在佩戴者手机轮询 LibreLinkUp 并写入 Health Connect。补上 HC 缺环；凭据不出家庭代码与手机 keystore。依赖手机后台执行，以及 Muse 连接器是否返回**原始样本**而非只有小时聚合。 | **[chosen]** — app leg of the 2+3 hybrid (see below). **[已选]** |
| 3. Server-side polling by the family agent 家人 agent 服务端轮询 | Independent of the phone; most reliable archive (SQLite in the agent's workspace). Does not populate Health Connect. 不依赖手机；归档最可靠（agent workspace 内 SQLite）。但不填 Health Connect。 | **[chosen]** — archive leg of the 2+3 hybrid, transitional (see below). **[已选]** |
| 2+3 hybrid 混合 | Both legs, two follower accounts (one consumer each). Health Connect filled + complete raw archive. 双腿并行，两个 follower 账号。HC 填满 + 原始归档完整。 | **[chosen 2026-12-19]** — see verdict below. **[已选]** |

Verdict (2026-12-19, empirical): the v0.1 test ran on a family phone
(Android 17) — write-only grant and 12 synthetic records OK — but the
Muse Health Connect connector's permission request **has no blood
glucose item at all** (screenshot-verified: Vitals lists only heart
rate / HRV / resting heart rate). Route 2 alone therefore cannot feed
the family agent, regardless of raw-vs-aggregate. Decision: **2+3
hybrid**. The app stays a pure bridge writing Health Connect only —
the lightest Play health-declaration tier (diabetes falls under
Medical / Diseases and Conditions Management; the internal-testing
track does not trigger the declaration at all, officially verified) —
and server-side polling by the family agent is a transitional archive
while Muse lacks glucose support, deliberately kept out of the app
binary so it never widens the app's review scope. If Muse later adds
glucose, the archive leg can retire.

裁定（2026-12-19，实测）：v0.1 在家人手机（Android 17）跑通——只写授权
与 12 条合成记录 OK——但 Muse Health Connect 连接器的权限申请**根本
没有血糖项**（截图实证：Vitals 只有心率/HRV/静息心率）。路线 2 单独
因此喂不到家人 agent，与原始/聚合之争无关。决定：**2+3 混合**。App
保持纯桥接、只写 Health Connect——Play 健康申报最轻档（diabetes 属
Medical / Diseases and Conditions Management 类；internal testing 轨
不触发申报，官方实证）——家人 agent 的服务端轮询是 Muse 不支持血糖
期间的过渡归档，刻意不进 app 二进制，永不扩大 app 审查范围。日后
Muse 支持血糖，归档腿可退役。

Install friction found by the same test: Advanced Protection (account
enrollment on any signed-in Google account, even with device
protection off) blocks sideloading and sideloaded updates; unenrolling
every account plus repeated Play Store force-stop/cache-clear (policy
cache refresh) was needed to install. Long-term distribution therefore
targets the Play internal-testing track, which bypasses the block.

同次实测发现的装机摩擦：Advanced Protection（任一登录 Google 账号的
账号级注册，即使 device protection 关）拦截侧载及侧载更新；须逐账号
unenroll + 反复 force-stop/清 Play Store cache（刷新策略缓存）才装上。
长期分发因此走 Play internal testing 轨，绕开拦截。

## 4. Health Connect design / Health Connect 设计 (2026-12-19)

- **Write-only**: declare only `WRITE_BLOOD_GLUCOSE`, no read permission,
  no INTERNET (v0.1). Sideloading needs **no Google certification** and no
  app registration; runtime needs the permissions-rationale activity and
  (Android 14+) the `VIEW_PERMISSION_USAGE` alias with
  `HEALTH_PERMISSIONS` category, or permission cannot be granted.
  Publishing via Google Play (even closed testing) is different: health
  apps declaration + permission review, write-only not exempt.
  **只写**：只声明写血糖权限，无读权限、无网络（v0.1）。侧载**不需要
  Google 认证**、无需注册；运行时需要权限说明 activity 与（Android 14+）
  `VIEW_PERMISSION_USAGE` 别名，否则授权不了。上 Play（含封闭测试）
  则不同：健康应用申报 + 权限审核，只写不豁免。
- **Schema**: `BloodGlucoseRecord` — `time` (UTC instant), `zoneOffset`
  (offset at measurement; for Libre data derived as local `Timestamp` −
  `FactoryTimestamp`), `level` (valid 0–50 mmol/L ≈ 0–900 mg/dL),
  `specimenSource = INTERSTITIAL_FLUID`, meal fields unknown. The schema
  has **no trend arrow** — Libre's TrendArrow is lost in Health Connect;
  the archive leg keeps it.
  **Schema**：time（UTC）、zoneOffset（测量时偏移；Libre 数据由本地
  Timestamp − FactoryTimestamp 导出）、level（0–50 mmol/L）、
  specimenSource=组织液、餐次未知。Schema **无趋势箭头**——Libre 的
  TrendArrow 在 HC 里丢失，归档腿保留。
- **Metadata**: `autoRecorded`, honest device attribution (real data:
  Abbott / FreeStyle Libre 3; synthetic: labelled synthetic).
  Deterministic `clientRecordId = "libre3:<epochSecond>"` (synthetic:
  `"synthetic:<epochSecond>"`) makes overlapping polls, retries, and
  reinstalls idempotent upserts within this app.
  **元数据**：autoRecorded、如实设备归属（真实数据 Abbott/Libre 3；
  合成数据标注 synthetic）。确定性 clientRecordId 使重叠轮询、重试、
  重装在本 app 内幂等覆盖。
- **Batching/quotas**: ≤1000 records per `insertRecords`, transactional
  (one bad record poisons the batch → pre-filter future timestamps and
  ≤0 / >900 mg/dL sentinels). Community-measured quotas (~1000 calls/
  15 min, 8000/day) are negligible at 15-minute cadence (~96 calls/day).
  No age limit on writing (the 30-day limit is read-side), so years of
  CSV history can be bulk-loaded. Background **writing** needs no
  background-read permission; WorkManager's 15-minute floor matches.
  **批量/限额**：每调用 ≤1000 条、事务性（一坏全坏 → 预过滤未来时间与
  越界哨兵值）。15 分钟节奏下限额可忽略（约 96 调用/天）。写入无年龄
  限制（30 天限制在读侧），多年 CSV 历史可批量导入。后台**写入**不
  需要后台读权限；WorkManager 15 分钟下限正好匹配。
- **Single writer rule**: `clientRecordId` dedup is per-app. Two apps
  writing the same Libre data = duplicates in raw reads. Keep exactly
  one Health Connect writer; package name + signing key fixed forever
  (changing either = new writer = full duplication). Uninstall does not
  delete written data; the app can delete its own records, and the user
  can delete per-app data in Health Connect settings.
  **单一写入者**：去重范围是单 app 内。两个 app 写同一数据 = 原始读
  重复。只保留一个 HC 写入者；包名 + 签名密钥永不变更（换任一 =
  新写入者 = 全量重复）。卸载不删已写数据；app 可删自己的记录，用户
  可在 HC 设置按 app 删除。

## 5. Why not local files / 为什么不用本地文件 (2026-12-19)

Muse agents run in cloud workspaces; they cannot read files on the
wearer's phone. Phone files reach an agent only via manual attachment,
cloud-drive sync, or paired-device capabilities (contacts/calendar, not
arbitrary files). So data must be **pushed** — into Health Connect
(read via connector) or to a server endpoint — never pulled from phone
storage. An "app writes a local file for the agent to read" design is a
dead end.

Muse agent 跑在云端 workspace，读不了佩戴者手机上的文件。手机文件
只能靠手动附件、云盘同步或配对设备能力（联系人/日历，非任意文件）
到达 agent。所以数据必须**推送**——进 Health Connect（经连接器读）
或到服务端点——不能从手机存储拉取。「app 写本地文件给 agent 读」
是死路。

## 6. Why no emulator test / 为什么不用模拟器测 (2026-12-19)

The family server (ARM, checked 2026-12-19) has no `/dev/kvm`; full TCG
emulation is too slow to be useful, and the decisive test — does the
Muse connector return raw samples — needs real Muse app pairing with a
real phone anyway. Verification path: JVM unit tests (mapping, dedup,
filtering, batching) in CI + on-device test on a family phone
(Android 17) before the wearer's phone. A GitHub Actions emulator
instrumented test was evaluated: Health Connect on emulator images and
permission-sheet automation add material CI complexity for a path the
phone test covers directly; skipped for v0.1, revisit if regressions
appear.

家人服务器（ARM，2026-12-19 实查）无 `/dev/kvm`，TCG 全模拟慢到无用；
且决定性测试——Muse 连接器是否返回原始样本——本来就需要真机配对。
验证路径：CI 里 JVM 单元测试（映射/去重/过滤/批量）+ 家人手机
（Android 17）真机测，再上佩戴者手机。GitHub Actions 模拟器
instrumented test 已评估：模拟器镜像的 Health Connect 与权限弹窗
自动化给 CI 增加实质复杂度，而真机测试直接覆盖该路径；v0.1 跳过，
出现回归再议。

## 7. Open decisions / 待定事项

- [decided 2026-12-19] 2+3 hybrid; connector has no glucose permission
  item at all. / 2+3 混合已定；连接器根本无血糖权限项。
- [open] Wearer's consent + dedicated follower email choice.
  / 佩戴者同意 + 专用 follower 邮箱选定。
- [open] Canadian account `FactoryTimestamp` string format — verify by
  test before relying on parsing (regional formats broke other tools).
  / 加拿大账号 FactoryTimestamp 格式须实测后才可依赖解析。
- [open] Play internal-testing distribution once the developer account
  clears identity verification; sideload until then.
  / 开发者账号身份审核通过后走 Play internal 轨分发；此前侧载。
- [open] Android developer verification rollout (from 2027) may add
  sideload friction; limited-distribution registration is the fallback.
  / Android 开发者验证（2027 起）可能增加侧载摩擦；有限分发注册兜底。

## 8. Security & privacy / 安全与隐私

- Credentials (future LibreLinkUp follower login) live only in the phone
  keystore / agent vault — never in this repo, chat, or logs.
  凭据（未来 follower 登录）只存手机 keystore / agent 保险库——永不进
  本仓、聊天或日志。
- Health data stays in Health Connect and the family agent's own
  workspace archive — never in shared dashboards or group chats.
  健康数据只存 Health Connect 与家人 agent 自己的归档——不进共享看板
  或群聊。
- Synthetic data is labelled synthetic in metadata; one-tap
  delete-my-records cleanup after testing.
  合成数据在元数据中如实标注；测后一键删除清理。
- Least privilege throughout: write-only permission, no network until a
  version actually needs it, single Health Connect writer.
  全程最小权限：只写权限、无需要不加网络、单一 HC 写入者。

## 9. v0.2: consent gate + developer menu (2026-12-19)

- **Pathway explanation + consent**: first run shows a long-form,
  plain-language explanation of why the app exists and the full data
  pathway (sensor → official app → Abbott cloud → LibreLinkUp follower
  sharing → this app as invited follower → Health Connect), what the
  app does not do (no Health Connect reads, no developer server,
  credentials only in the phone keystore), and the user's three
  independent off-switches. No function is reachable before explicit
  agreement; agreement persists; the explanation stays re-readable
  from the main screen. The pathway is stated plainly so users judge
  for themselves.
  **通路说明 + 同意门**：首次运行展示长篇通俗说明——为什么做这个
  app、完整数据通路（传感器 → 官方 app → Abbott 云 → LibreLinkUp
  follower 分享 → 本 app 以受邀 follower 身份读取 → Health
  Connect）、不做的事（不读 HC、无开发者服务器、凭据只存手机
  keystore）、三个独立的停用开关。未明确同意不进入任何功能；同意
  状态持久化；说明可在主屏重看。通路说清楚，用户自己判断。
- **Developer menu** (tap version label 7 times): a Play reviewer
  likely has no LibreLinkUp account or data, so the menu imports a
  locally built mock payload with the **same structure** as a real
  LibreLinkUp packet through the **same** parse → map → write pipeline
  (no back-door write path). Mock values cycle 888/777/666 mg/dL —
  obviously fake, but within Health Connect's 900 mg/dL cap (999
  would poison the transactional batch). Mock records carry a `mock:`
  clientRecordId prefix and mock device attribution; deletion is by
  exact id list for that prefix only, so it can never delete real
  (`libre3:`) records. A separate button cleans up v0.1 `synthetic:`
  records the same way.
  **开发者菜单**（版本处连点 7 次）：Play 审核员大概率没有
  LibreLinkUp 账号和数据，菜单导入本地构造的 mock 数据包——结构与
  真实 LibreLinkUp 包相同，走同一条解析 → 映射 → 写管线（无后门
  写路径）。Mock 值 888/777/666 mg/dL 循环——一眼假，但在 HC
  900 mg/dL 上限内（999 会毒化事务批）。Mock 记录带 `mock:` ID
  前缀与 mock 设备归属；删除按该前缀精确 ID 列表，绝不误删真实
  （`libre3:`）记录。另有按钮同法清理 v0.1 `synthetic:` 记录。
- **Still no network**: v0.2 declares no INTERNET and no read
  permission; real LibreLinkUp polling and the server archive leg are
  both pending (archive leg on hold for a family decision). The
  pipeline structure is what this version verifies.
  **仍无网络**：v0.2 不声明 INTERNET 与读权限；真实轮询与服务端
  归档腿都未接（归档腿等家人再想）。本版验证的是管线结构。

- **v0.2.1 layout**: targetSdk 37 draws edge-to-edge, so every screen
  pads its root by the system-bar insets (Views equivalent of
  safeDrawingPadding) — content never sits under the status bar or
  navigation buttons. Explanation copy is capped at roughly half a
  screen: why, one pathway chain, what it doesn't do, off-switches.
  **v0.2.1 版面**：targetSdk 37 默认 edge-to-edge，各界面根布局
  按 system-bar insets 加 padding，内容不被状态栏/导航按钮遮挡；
  说明文案控制在约半屏：为什么做、一条通路链、不做的事、停用开关。

Official reference / 官方说明: Abbott, "What is the LibreLinkUp App?" — https://www.freestyle.abbott/en-ca/support/what-is-the-librelinkup-app.html
Abbott, "How LibreLinkUp App Works" — https://www.freestyle.abbott/en-ca/support/how-does-the-librelinkup-app-work.html

## 10. v0.3: real connection, three-section main screen (2026-12-19)

- **Mock "random values" root cause / mock「随机值」根因**: the mock
  values were always fixed 888/777/666 mg/dL, but Health Connect on a
  Canadian phone displays mmol/L — 49.3 / 43.1 / 37.0 — which does not
  look obviously fake. Fix is presentation, not data: the developer
  menu now lists the exact readings to be written (time + mg/dL +
  mmol/L), explains it simulates a scheduled collection, and after
  writing tells the user to check manually (Settings → Health Connect
  → Blood glucose → LibreBridge) because the app has no read access.
  值一直是固定 888/777/666 mg/dL，但加拿大手机 HC 以 mmol/L 显示
  （49.3/43.1/37.0），看不出假。修的是呈现：dev 菜单列出待写入
  读数（时间+双单位）、说明模拟定时采集、写入后提示手动检查路径
  （app 无 read 功能）。
- **No OAuth exists / 无 OAuth**: LibreLinkUp has no OAuth/SSO; the
  only login is email+password exchanged for a JWT (authTicket,
  community-observed validity ~6 months). Design: password entered
  once at connect, token cached encrypted in the keystore; the app
  never saves the password (owner ruling 2026-12-19: system autofill
  entry, use-and-discard, token-only storage; on expiry the user
  reconnects via autofill). No token-paste entry (worse for ordinary
  users, hard to explain to Play review). The dedicated follower
  account is low-value and revocable by the wearer anytime; copy says
  so. / LibreLinkUp 无 OAuth/SSO，唯一登录是邮箱+密码换 JWT
  （约 6 个月）。密码连接时输入一次、token keystore 加密缓存；不保存密码（Bill 裁定：autofill 输入、用后即弃、只存 token）；autofill 降低摩擦；不做 token 粘贴入口。
- **Three sections / 三区**: (1) Connect — follower email+password,
  frequency choice 15/30/60 min (WorkManager periodic, 15 = platform
  floor), last-collection status. (2) Health Connect — grant button
  disabled once granted, revoke enabled (revokeAllPermissions), and
  vice versa. v0.3.1 field fixes: the app theme is explicitly Light
  (the dark Material parent made EditText/RadioButton text white on
  white cards; inputs/radios now also carry explicit colours), button
  selectors have real disabled states (a disabled Grant previously
  still looked bright), and the dev dialog uses an opaque light
  theme with scrollable content. Programmatic revoke is verified by
  re-reading the granted set: Google warns the change may not be
  reflected in Health Connect until the app restarts, so if it still
  shows granted the UI says so and offers Health Connect settings
  instead of pretending removal took effect. (3) Optional permissions — unrestricted battery,
  background data, unrestricted mobile data (Data Saver exemption),
  each with why / what happens without, plus a jump to App info
  settings (no direct deep link exists to the sub-pages; the path is
  spelled out). INTERNET is explained as required, not optional:
  v0.3 declares it because real collection needs it; it is a normal
  permission granted automatically. Health permission stays
  write-only; still no READ_*.
- **Collection / 采集**: Canada endpoint api-ca.libreview.io, follower
  login + connections + graph, method borrowed from community
  uploaders (nightscout-librelink-up), no code copied. Token cached
  and reused until rejected (repeated logins risk lockout); one
  follower account = one consumer. Writes go through the same
  GlucosePipeline (libre3: ids, Abbott/FreeStyle Libre 3 attribution,
  zoneOffset = local − Factory, future/sentinel pre-filtered).
  Usage: one graph request per run — 96/day at 15 min, 48 at 30,
  24 at 60; login only on token rejection.
- **Advisor copy/UI disposition / 顾问文案 disposition** (external
  advisor, public upstream skill links shared per owner clarification;
  no internal capability files): consent + section copy rewritten in
  plain language — adopted (EN+ZH, half-screen kept). Icon concept
  (teal field, white bridge, amber droplet, safe-zone art) — adopted
  as adaptive vector icon. Two-phone bridge illustration — adopted on
  consent screen. Layout advice (single ScrollView, 48dp+ targets,
  radio frequency row, status under Connect) — adopted; follow-up
  corrections (IME insets, 16sp body, minHeight not fixed height) —
  adopted. Switch rows for optional permissions — not adopted: these
  are system settings the app cannot toggle, so explanation + settings
  jump is the honest control.

## 11. v0.3.2: direct settings entries, required badge, pathway chain (2026-12-19)

- **Optional-permission buttons / 可选权限直达**：each item opens its
  own most-direct system entry; App info is only a fallback.
  Background data and unrestricted mobile data use the official
  `ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS` with a
  `package:` URI, landing on this app's data-usage page where both
  toggles live. Battery deliberately does **not** use the one-tap
  `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` dialog: it requires
  declaring `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, which Google Play
  restricts to apps whose core function breaks under Doze. Collection
  here is delayed by Doze, not broken (WorkManager + overlap window),
  so claiming the exemption would risk review rejection; instead the
  button opens `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` (the
  list, no permission) and the copy says to find LibreBridge and
  choose Unrestricted. 电池项不用一键豁免弹窗：该权限 Play 受限
  （Doze 须破坏核心功能才许），本 app 只是延迟不算破坏，声明它
  有审核风险；改跳电池优化列表页并说明找 LibreBridge 选不受限制。
- **Internet = Required / 互联网必需徽章**：amber lock badge next to
  the Internet title, visually distinct from the three optional
  items; copy unchanged (normal permission, granted automatically).
- **Illustration & trademarks / 插图与商标**：the two-phone boxes are
  replaced by a self-drawn chain — sensor patch → phone → cloud →
  phone → heart/chart — with text labels (Sensor / Libre app /
  Abbott cloud / LibreLinkUp / Health Connect). Conclusion: do not
  embed Abbott or Google logo artwork. Nominative text mention of
  LibreLinkUp / Health Connect is fine; embedding their brand marks
  in our UI risks trademark misuse and Play impersonation-policy
  flags, for zero functional gain. 结论：不嵌入雅培/Google 商标
  logo；文字提及（nominative）可以，logo 嵌入有商标与 Play 冒充
  政策风险。Consent copy shortened again; the screen aims to fit
  one screen with scrolling as fallback.
- **Dev-menu verification / dev 菜单验证**：after writing or deleting
  mock records, an "Open Health Connect to check" button appears,
  using the official `getHealthConnectManageDataIntent` (fallback:
  Health Connect home). No public deep link reaches the
  Blood glucose → LibreBridge entries page, so the status text keeps
  the manual path. 写/删 mock 后出现一键打开 Health Connect 按钮
  （官方 manage-data intent，兜底 HC 主页）；无公开直达血糖条目页
  的深链，状态文字保留手动路径。
- **Mock units / mock 单位**：display follows the locale measurement
  system (no permission): Canada/most regions mmol/L, US mg/dL.
  Fake pattern is generated in the user's unit — 49.9/44.4/39.9
  mmol/L or 888/777/666 mg/dL — converted to mg/dL for the payload;
  99 mmol/L / 999 mg/dL would exceed the Health Connect cap. Dev list
  shows the user's unit first, the other as secondary. 显示跟随
  locale 计量单位（加拿大 mmol/L、美国 mg/dL），假值按用户单位
  生成后换算入包，主显用户单位、副标另一单位。
- **Stale revoke state / 撤销状态滞后 (v0.3.3, corrected v0.3.4)**:
  v0.3.3 hypothesised the granted list merely lagged after in-app
  `revokeAllPermissions()`. Device retest 2026-12-19 disproved it:
  starting not-granted, a fresh grant through the system screen
  showed granted (app + Health Connect UI), yet `insertRecords`
  still threw `SecurityException` and nothing was written. Root
  cause: on Android 14+ programmatic revocation takes effect only
  on app restart (Google-documented), and the earlier in-app
  revoke left the package/process in a zombie state where the
  running process keeps the revoked view even after re-grant.
  v0.3.4 fix: Remove no longer calls `revokeAllPermissions()` —
  it opens Health Connect settings (Google's recommended route);
  the stale marker is process-level only (never persisted, so a
  full restart — the documented cure — starts clean; v0.3.3's
  persisted marker is cleared); a write/delete
  `SecurityException` shows a one-line "fully close and reopen"
  hint. v0.3.3 假设 granted 列表只是滞后，被实测推翻：fresh
  grant 后同进程写入仍被拒。真因是 Android 14+ 程序化撤销只在
  app 重启后生效、旧撤销把进程留在僵尸状态。v0.3.4：Remove 改
  跳 HC 设置、标记改进程级、被拒时一行提示完全关闭重开。
- **Connect / frequency split / 连接与频率拆分 (v0.3.3)**: follower
  sign-in and collection frequency are separate cards; frequency
  changes take effect independently, no reconnect needed.

## 12. v0.4.0: 3-tab main screen, native-unit mock (2026-12-19)

- **Zombie state cleared / 僵尸状态已清**: after uninstall +
  reinstall, Grant -> dev Write and Delete mock both succeeded on
  device (2026-12-19). 卸载重装后授权、写入、删除均成功。
- **No public deep link to Blood glucose / 无公开深链直达血糖页**:
  checked 2026-12-19 — the public Health Connect surface offers
  only `getHealthConnectManageDataIntent` (data-management screen)
  and `ACTION_HEALTH_CONNECT_SETTINGS` (settings home); no public
  intent/extra reaches a specific data type's Today page, and
  `ACTION_MANAGE_HEALTH_DATA` is a system API. The check button
  keeps the manage-data intent plus the manual path text; no
  guessed/non-public component jumps. 公开面只有数据管理页与
  设置主页两个入口，无直达某数据类型的公开 Intent；保留现状+
  手动路径说明，不用猜测的 component 硬跳。
- **Mock native unit / mock 原生单位**: v0.3.2 converted the
  mmol/L fake pattern to mg/dL for the payload, so Health Connect
  displayed 39.935/44.439 — not obviously fake. v0.4.0 carries a
  native value+unit on each mapped point; mmol/L-locale mock is
  written via `BloodGlucose.millimolesPerLiter(49.9/44.4/39.9)`,
  mg/dL-locale via `milligramsPerDeciliter(888/777/666)`. Real
  LibreLinkUp data stays mg/dL-native, unchanged. mmol/L 假值
  原生写入，HC 显示整齐 49.9/44.4/39.9；真实数据仍 mg/dL 原生。
- **3-tab layout via Google Stitch / Stitch 三 tab 布局**: layout
  scheme generated with Google Stitch (public app material only,
  ~3 daily credits of 400). Disposition: adopt — bottom tab bar
  (Connect incl. frequency / Health Connect / Optional), status
  banner + sign-in card on Connect, permission card on Health,
  optional rows + Required badge on Optional, calm teal, generous
  whitespace; adapt — plain Views tab bar instead of Material
  bottom navigation (no new dependency), version label kept
  visible above the tab bar so the 7-tap developer menu stays
  reachable from every tab; not adopted — dark-mode variant
  (deferred), top-tabs variant (bottom bar chosen). 采纳底部
  三 tab 与卡片组织；plain Views 实现不引新依赖；版本标签常驻
  tab 栏上方保 dev 入口；深色模式暂缓。

## 13. v0.4.1: UI polish (2026-12-19)

- **Disposition / 取舍**: direct edit, no Stitch/advisor round —
  Bill's itemized feedback was specific enough; layout/copy only,
  no behaviour change. 直接按 Bill 逐条改，未再走 Stitch。
- **Tabs renamed / tab 改名**: Connect -> LibreLinkUp, Health ->
  Health Connect; sign-in card title becomes "Follower sign-in" to
  avoid duplicating the tab name. Tagline shortened to one line
  ("Libre readings -> Health Connect.", maxLines=1). 页首一行。
- **Version into Optional / Version 收进 Optional**: the version
  label (7-tap developer-menu entry) moves from above the tab bar
  into the Optional tab, giving LibreLinkUp / Health Connect tabs
  the space. Dev entry remains reachable there. dev 入口随之在
  Optional 内。
- **Frequency visible / 频率露出**: connect help shortened and
  card top margin tightened so the frequency card shows on the
  first screen; label notes 15 min is the fastest background
  interval Android allows (WorkManager floor; LibreLinkUp graph
  data is 15-min granularity). 介绍精简、频率首屏可见。
- **Internet-required before consent / 同意前明示 Internet 必需**:
  the required-Internet explanation moves (condensed) into How it
  works & your data, immediately before "By continuing, you agree
  to use LibreBridge this way" — same screen serves as the consent
  gate, so users see it before continuing. Optional tab keeps the
  Required badge with a one-line summary, no duplicated essay.
  The "Each button opens its own setting" hint is deleted (buttons
  are self-evident); the battery-list instruction folds into the
  battery item itself. 删冗余提示，电池说明并入本项。
- **Pathway chain / 通路链**: Sensor -> Libre app -> LibreLinkUp
  -> LibreBridge -> Health Connect. Abbott cloud node dropped to
  save space; LibreBridge itself (bridge arch + droplet) now drawn
  between LibreLinkUp and Health Connect. 去云节点、画上
  LibreBridge 本身。

## 14. v0.4.2 badge + dev note / 徽章与 dev 说明 (2026-12-20)

- **Required badge restored/prominent / 必需徽章恢复显眼**: the
  amber lock "Required / 必需" badge on the Optional tab's Internet
  row gets explicit padding/min-height/larger text, and the consent
  screen gains a "Required: Internet / 必需：互联网" badge under
  the explanation, so the one non-optional permission stays visually
  distinct from the three optional settings. Optional 徽章加显眼
  padding，同意页新增同款徽章。
- **Dev mock timing note / dev mock 时间说明**: developer-menu copy
  states mock times are set automatically to the last ~3 hours
  (12 readings, 15 minutes apart, newest about 15 minutes ago;
  matches MockData.buildPayload), so reviewers look under "Today"
  in Health Connect. 说明 mock 时间自动设为最近约 3 小时。

## 15. v0.4.3 connection-status observability / 连接状态可观测性 (2026-12-20)

- **Problem / 问题**: with a no-data follower account, v0.4.2 could
  not prove sign-in worked: login succeeded, the connections list was
  empty, and the app reported "Couldn't connect (AuthException)" —
  indistinguishable from a wrong password. No viewable log existed
  (only a last-check line after a successful poll). 无数据账号登录成功
  却报连接失败，与密码错误无法区分，且无可查看 log。
- **Four states / 四种状态**: not connected / signed in waiting
  (0 shared connections, invite pending) / connected to N shared
  connection(s) / saved sign-in not yet verified. The connect result
  and the persistent status line both use them; credentials are saved
  only after sign-in is verified, so the UI never claims a failed
  connection. 状态行明确区分四态，凭据验证成功后才保存。
- **Waiting state is live / 等待态是活的**: the 0-connections session
  token is cached (patientId empty), scheduled polls re-check the
  connections list with the token, and collection starts by itself
  once the invite is accepted — no password re-entry. 邀请被接受后
  自动开始采集，无需重新输密码。
- **Last round + history / 最近一轮与历史**: last-check line covers
  written count, waiting, fetched-but-no-HC-permission (fetch runs
  before the permission check so connection proof is not masked),
  auth expiry, and error code with time. The developer menu lists
  the last 10 rounds (time, outcome/error code, record count,
  connection count) — local only, never credentials, tokens, or
  glucose values. Disconnect clears the history. dev 菜单可看最近
  10 轮 log，只有条数与错误码。

## 16. v0.4.4 log copy + anonymisation + no-storage copy (2026-12-20)

- **One-tap log copy / 一键复制 log**: developer menu gains "Copy
  full log (anonymised)" (clipboard) for copy/paste bug reports:
  version, export time, masked follower email, masked patient name +
  patient-id hash tag, connection count, and the recent-round lines.
  The v0.1 legacy synthetic-data delete button/function is removed
  to make room (mock delete stays; v0.1 records, if any remain, are
  deletable in Health Connect settings). dev 菜单加一键复制全部
  log，删 v0.1 legacy 删除按钮腾地方。
- **Anonymisation audit + layer / 匿名化审计与层**: audit found the
  round history/log already carried only counts and internal error
  codes, names were never parsed, and response bodies never enter
  errors. v0.4.4 adds an explicit layer so exports stay safe by
  construction: names masked at parse time ("Bill Chen" ->
  "B*** C***", real name never stored/shown/logged), patient id as
  SHA-256 hash tag (`patient#xxxxxxxx`), email masked
  (`b***@e***.com`), free text scrubbed (emails/UUIDs/long tokens)
  before logcat or export, history error field restricted to short
  internal codes, glucose values never logged (counts only). Main UI
  on the owner's phone may show real values; exported text may not.
  姓名解析时即匿名、patient id 哈希标签、邮箱掩码、自由文本
  scrub、血糖值永不入 log。
- **Handles/moves, never stores + HIPAA wording / 只搬运不存储与
  HIPAA 措辞**: consent screen and privacy policy state prominently
  that LibreBridge handles and moves readings but never stores them
  (memory-only pass-through into Health Connect; only the encrypted
  login token + small status/log metadata stay on the phone), and
  that it is "designed with HIPAA privacy principles in mind —
  minimum necessary, no storage". Explicitly not a
  HIPAA certification/compliance claim: HIPAA binds healthcare
  providers and their partners (covered entities/business
  associates), not an app like this. 同意页与隐私政策明示只处理
  搬运、绝不存储，按 HIPAA 隐私原则设计，但不宣称 HIPAA 认证。
- **Full log, manual clear, live refresh / 全量 log、手动清空、
  实时刷新** (Bill 2026-12-20 bug report): the dev log did not
  refresh — root cause was a static snapshot taken when the menu
  opened (display and copy both used it). Fixed: fresh read on
  open, Refresh button, auto-refresh every 5 s while open, and
  copy re-reads at copy time. Retention is now full until manual
  clear (no 10-round truncation; one short line/round, ~96/day;
  disclosed safety cap 100,000 rounds ≈ 2.8 years at 96/day).
  Display shows the latest 100 with total count; copy exports the
  full log. Disconnect no longer clears the log — only the manual
  Clear log button does. 根因是打开菜单时的静态快照；现打开/
  手动/每 5 秒/复制时均新鲜读取，全量保留至手动清空，断开
  连接不清 log。
- **Event log + troubleshooting header / 事件日志与排障环境头**
  (Bill 2026-12-20): log expands from rounds to events — button
  taps (Connect/Disconnect/Grant/Revoke jump/frequency/optional
  settings/dev mock write-delete/copy/clear), screen/tab entries
  (consent, tabs, dev menu), app foreground/background, permission
  grant/revoke detection, WorkManager schedule/cancel, and each
  action's outcome (success/failure/state change/counts). Round
  events carry endpoint region (api-ca), HTTP status/error class,
  retry attempt, graph points, written count, duration, uptime.
  Copy export tops with an environment header: app version,
  Android version/API, device model, locale/unit, timezone, HC
  permission state, battery-optimisation state, background-data
  restriction, network type, frequency, consent state, token
  presence/expiry (never the token). Never recorded: password,
  token, plaintext name/patient id/email, glucose values. 事件
  日志记录动作与后果，复制置顶环境头，全匿名。
- **Tab order / tab 顺序** (Bill 2026-12-20): Health Connect
  first (default tab), LibreLinkUp second, Optional third.
  Health Connect 第一（默认打开）、LibreLinkUp 第二、Optional 第三。

## 17. v0.4.5 LibreView CSV import, stats, patient gate (2026-12-20/21)

- **Log two fixes / log 两小修**: (1) the env-header field
  `background-data-restricted` was itself scrubbed to
  `[redacted]` — the long-token scrub now requires a digit, so
  hyphenated field names survive while real tokens still redact.
  (2) Connect failure carries a distinguishable code: `HTTP <n>`
  for transport rejection, `login-status-<n>` for Abbott's
  HTTP-200-with-non-zero-API-status sign-in rejection (wrong
  password), `session-expired` for a dead token. 环境头字段名
  不再被 scrub 误伤；连接失败带可区分错误码。
- **LibreView CSV import / CSV 导入**: SAF file picker (no storage
  permission), preview (importable count, date range, skipped
  no-value/invalid counts) before writing, batches of 1000.
  Historic/Scan glucose in the file's native unit; Device
  Timestamp (device-local) interpreted in the phone zone;
  clientRecordId `libre3:<epochSecond>` — the same scheme as
  LibreLinkUp collection, so backfill and collection dedup
  against each other. The metadata-line name is masked at parse
  time (preview identity check), the serial number (an unstable
  UUID placeholder in no-device accounts, different between
  exports) is never read, stored, or used. SAF 选文件、预览后
  写入；与采集同 ID 方案互去重；姓名解析即掩码、s/n 不读不存。
- **Source marking / 数据来源标记**: both real sources write
  device manufacturer Abbott, model FreeStyle Libre 3, specimen
  interstitial fluid, recordingMethod autoRecorded. CSV import is
  autoRecorded, not manualEntry: the sensor recorded the
  readings; the file import is transport, not hand entry, and
  manualEntry would falsely claim typed values while making
  device attribution optional. No UDI/serial ever written. Mock
  stays LibreBridge/mock with `mock:` ids. 两真实来源均标
  Abbott/FreeStyle Libre 3 + autoRecorded（导入是搬运不是手录）。
- **HC tab sections + stats / HC tab 结构与 stats**: section 1 =
  write permission; section 2 = CSV import + coverage stats;
  section 3 = LibreLinkUp collection coverage stats. Stats store
  only merged coverage intervals + last import time (dates and
  distinct 15-minute-slot counts, e.g. "2026-12-01 to 2026-12-20,
  1,234 records") — overlapping rounds merge, never inflate, and
  no readings are kept, consistent with the no-storage copy.
  只存覆盖区间与上次导入时间，不存读数。
- **Dev toggle + mock redesign / dev 开关与 mock 重设计**: dev
  menu toggle chooses write-mock vs one real collection round
  (persisted, mock default). Mock is now a LibreView-shaped CSV
  packet (Device / Device Timestamp / Record Type / Historic
  Glucose fields), 4 readings 15 minutes apart ending ~15
  minutes ago, mapped by the same LibreViewCsv field mapping as a
  real import; locale-native obviously-fake values kept. Mock id
  field is Health Connect metadata clientRecordId `mock:<epoch>`
  (real: `libre3:<epoch>`), device LibreBridge/mock — delete by
  prefix can never match real records. Mock 按真实 LibreView
  字段映射、3–5 条；特殊 id 是 clientRecordId 前缀。
- **Patient-identity gate / 病人身份防污染闸** (Bill 2026-12-21):
  Health Connect has no patient-name check — records belong to
  the app/device, so a family member's share connected on the
  wrong phone would write their readings into this owner's
  Health Connect. First sight of a new/changed connection
  (patient hash differs from the confirmed one) pauses all
  writing (connect, polls, dev real collect) and the UI shows
  the masked name + patient hash tag asking the user to confirm
  this is the phone owner's own data; confirmed hash locks in,
  a different patient re-triggers. CSV preview likewise shows
  the masked "Generated by" name for confirmation. Only hash +
  masked name stored, never the real name/id. HC 无姓名核对，
  新连接先暂停、掩码姓名+hash 确认是本机主人数据才写；CSV
  预览同理明示 Generated by 掩码。
- **Name mask shape / 姓名掩码** (Bill 2026-12-21): first+last
  letter per part ("Bill Chen" -> "B***L C***N") everywhere
  (log, gate confirmation, CSV preview), so family members
  sharing an initial stay distinguishable; parts of length <= 2
  keep first letter only. 一头一尾掩码全 app 统一。
- **Declining confirmation / 选否后果** (Bill 2026-12-21): choosing
  Not now writes nothing for that connection and pauses its
  collection — polls may keep checking connection state but never
  pull or write that patient's readings (gated fetch throws before
  the graph request). Status line shows "Not confirmed — nothing
  written" with the masked name, a Re-confirm entry stays
  available to change to yes anytime, and declining never
  auto-disconnects or drops the token. The decline is logged
  (masked). CSV preview decline = cancel this import, nothing
  written. 选否不写不拉、采集暂停、保留重新确认入口、不自动
  断开/删 token；CSV 选否即取消本次导入。
- **Decline semantics revised / 选否语义修正** (Bill 2026-12-21
  00:07–00:09, supersedes the not-pulled wording above): declining
  may still pull the patient's readings for statistics only —
  coverage metadata (count/range/last pull) updates, values are
  discarded, nothing written to Health Connect or stored. CSV
  decline cancels the import, writes nothing, and shows the
  would-import statistics (importable count/range/skipped) for
  judgement. Dev mock mode likewise holds real data to
  stats-only even for a confirmed patient (only mock is written;
  UI/log state mock mode explicitly; mock mode takes effect once
  the dev menu has been opened, so normal users are unaffected).
  选否可拉取仅统计后丢弃；CSV 选否给「如果导入」统计；mock
  模式下真实数据同样只统计不写。

## 18. v0.4.6 姓名 hash 闸与布局整理 (2026-12-21)

### 中文

- **病人身份闸与污染风险**：Health Connect 没有病人姓名核对，也没有多账号概念——它是随 Android 用户 profile 走的设备级单一健康库，没有主人姓名 API，记录只归写入的 app 与 device 标记。家人把 LibreLinkUp share 连到错误的手机，读数就会写进这台手机主人的 Health Connect，事后只能按记录 id 逐条清理。因此写入前必须由 LibreBridge 自己核对「这是谁的数据」。
- **只存姓名 hash**：主人首次确认姓和名（同意后第一件事弹窗，或 Health Connect tab 第二 section 随时确认/更改），app 仅保存 `<first name> <last name>` 规范化（去空白、统一小写）后的 SHA-256 hash 与掩码姓名，绝不保存真实姓名。LibreLinkUp 连接与 LibreView CSV 的「Generated by」姓名在解析时即算 hash 并丢弃原文；hash 相同才正常写入，不同则暂停写入、显示掩码姓名要求重新确认，全程不显示 patient id。重新确认选是即把该姓名 hash 记为本机主人姓名。
- **profile 预填不可行**：原拟用 Android user profile 名预填供确认/修改，实测 UserManager.getUserName 需 MANAGE_USERS 等特权权限（lint 2026-12-21 证），联系人「我」名片需 READ_CONTACTS——为预填加权限违反最小权限，故手动输入，不预填。
- **选否仅统计丢弃**：重新确认选否（或主人姓名未确认）时可拉取读数仅作统计——更新覆盖区间/条数/最近拉取等元数据后丢弃数值，不写 Health Connect、不存储、不自动断开、不删 token，保留重新确认入口。CSV 预览选否即取消导入、什么都不写，但给出「如果导入」的统计供判断；记录数为 0 或文件损坏（非 LibreView 导出）时导入按钮灰掉、只能取消，避免把空文件误读成导入成功。
- **mock 模式只写 mock**：dev toggle 状态持久化；mock 模式开启时即使病人姓名已确认，真实读数也只统计丢弃、只写 mock，Health Connect tab 顶部高亮显示 mock 状态，防止测试会话被误读为真实采集；toggle 说明大幅压缩，细节以本文档为准。
- **掩码一头一尾固定 3 星**：姓名掩码保留每部分首尾字母、中间固定 3 个 `*`（如 B***L C***N），不随姓名长度变化以免泄露长度；≤2 字母只留首字母。log、确认弹窗、CSV 预览全 app 统一。
- **stats 只存元数据**：CSV 与 LibreLinkUp 覆盖 stats 只存合并覆盖区间、上次导入/采集时间与去重后的 15 分钟槽条数，不存读数，与「只搬运不存储」文案一致。LibreLinkUp stats 移到 LibreLinkUp tab 第二 section（频率之前），因为它描述的是采集状态；Health Connect tab 依次为 permission、主人姓名确认、LibreView 导入——先确认「写给谁」再导入。
- **Connect/Disconnect 确认闸**：连接有效且密码为空时 Connect 灰掉（密码不保存，重新登录必须输入；无事可做时不给可点按钮），密码非空才可按；token 仍有效时按 Connect 会重设 follower 连接（替换已存 token、可能触发登录限流），先提醒确认才继续；Disconnect 删 token 前先确认，说明已写入的读数保留、可随时重连。Optional tab 去掉 Internet section——Internet 必需已在同意前「How it works & your data」明示，重复堆文案只会稀释可选三项。

### English

- **Patient-identity gate and pollution risk**: Health Connect has no patient-name check and no multi-account concept — it is a device-level store following the Android user profile, with no API for the owner's name, and records belong only to the writing app and its device marking. A family member's LibreLinkUp share connected on the wrong phone would write their readings into this phone owner's Health Connect, cleanable afterwards only record by record. LibreBridge must therefore check "whose data is this" itself before writing.
- **Name hash only**: the owner confirms first and last name once (first popup after consent, or anytime in the Health Connect tab's second section); the app stores only the SHA-256 hash of the normalised "<first name> <last name>" (trimmed, single-spaced, lowercased) plus the masked name — never the real name. LibreLinkUp connection names and the LibreView CSV "Generated by" name are hashed at parse time and the original discarded; a matching hash writes normally, a different hash pauses writing and asks for masked-name re-confirmation, and no patient id is shown anywhere in the flow. Confirming re-confirmation records that name hash as the phone owner's.
- **Profile prefill not viable**: prefilling from the Android user profile name was planned, but UserManager.getUserName requires a privileged permission (MANAGE_USERS etc., lint-verified 2026-12-21) and the contacts "me" card needs READ_CONTACTS — neither is worth a permission for a prefill, so entry is manual with no prefill.
- **Decline = statistics only, then discard**: declining re-confirmation (or an unconfirmed owner name) may still pull readings for statistics — coverage metadata (range/count/last pull) updates, values are discarded, nothing is written to Health Connect or stored, and declining never disconnects or drops the token; the re-confirm entry stays. CSV preview decline cancels the import, writes nothing, and shows the would-import statistics for judgement; a 0-record or corrupted (non-LibreView) file greys the Import button so only Cancel is possible, rather than letting an empty file read as a successful import.
- **Mock mode writes only mock**: the dev toggle state is persistent; while mock mode is on, real readings are statistics-only even for a confirmed patient and only mock is written, with a highlighted mock banner on the Health Connect tab so a test session cannot be misread as real collection; the toggle explanation is compressed to a few lines, with this document as the detail of record.
- **Mask: first+last letter, fixed three stars**: name masks keep each part's first and last letter with a fixed "***" between (e.g. B***L C***N), never varying with name length so length does not leak; parts of length <= 2 keep the first letter only. One shape across log, confirmation dialogs, and CSV preview.
- **Stats are metadata only**: CSV and LibreLinkUp coverage stats store only merged coverage intervals, last import/collection time, and deduplicated 15-minute-slot counts — never readings — consistent with the handles-and-moves-never-stores copy. LibreLinkUp stats move to the LibreLinkUp tab's second section (before frequency) because they describe collection state; the Health Connect tab runs permission, owner-name confirmation, then LibreView import — confirm "writing for whom" before importing.
- **Connect/Disconnect confirmation gates**: Connect is greyed while the password is empty (the password is never saved, so a fresh sign-in always needs it; no live button when there is nothing to do) and enables once a password is typed; pressing Connect with a still-valid token resets the follower connection (replaces the saved token, may trip login rate limits), so it warns and asks first; Disconnect confirms before deleting the token, stating that readings already written stay and reconnecting is always possible. The Optional tab drops its Internet section — Internet-required is already stated before consent in "How it works & your data", and repeating it only dilutes the three optional items.

## 19. v0.4.7 姓名弹窗不可见与对比度机械门 (2026-12-21)

### 中文

- **根因**：同类 UI 问题第三次发生（v0.3.0 输入框白字白底、v0.3.1 dev 弹窗半透明不可读、v0.4.6 主人姓名弹窗两输入框字体色与底色一样、autofill 黄底高亮下看不见，且 hint 本身不可见、无从分辨哪个是名哪个是姓）。三次根因相同：程序化创建的 view 没有显式指定 textColor/hintColor/background，继承主题色在弹窗上下文里不可靠——activity 主题与 dialog 主题不同，继承结果随上下文漂移。修复：姓名弹窗每框上方加明确标签（First name / Last name，双语）、hint 写明与 Abbott 账号一致、每 view 显式指定文字/提示/背景色与 padding、autofill hint 用 givenName/familyName 字符串（View 无对应常量，CI 编译证）使自动填充填对框且深色字在高亮底上可读；dialog 主题同时钉死 textColorSecondary/textColorHint/editTextColor；审计其余 dialog 输入——程序化 EditText 仅此一处，布局输入框已用显式 Input style，隐私说明页 TextView/ScrollView 颜色一并钉死。
- **机械门**：靠人记得检查已证明无效，改为 CI 机械门 `UiContrastGateTest` 扫描源码：布局每个 EditText 必须用 @style/Input（钉死三色）或逐项声明 textColor/textColorHint/background；Input style 本身必须含三色；程序化 EditText(...) 所在文件必须调用 setTextColor/setHintTextColor/setBackground。缺一即 CI 失败。对比度/insets/状态灰显清单同步写入 android-kotlin custom skill 本地覆盖，编程时默认执行。
- **姓名未确认双导入灰掉**：主人姓名 hash 为空时，LibreLinkUp Connect 与 LibreView CSV 导入按钮都灰掉，两处导入旁明示原因（先确认主人姓名、确认前导入禁用、防写进别人的 Health Connect）。后台轮询本就对未确认病人只统计不写（PatientGate），UI 灰掉是把同一闸提前到入口，避免用户先连接/选文件才发现写不进去。

### English

- **Root cause**: the same UI failure for the third time (v0.3.0 white-on-white inputs, v0.3.1 translucent dev dialog, v0.4.6 owner-name dialog fields rendering text/hint same-colour-as-background, invisible under the yellow autofill highlight, with no way to tell first from last name). One root cause each time: programmatically created views did not specify textColor/hintColor/background explicitly, and inherited theme colours are unreliable inside a dialog context — activity and dialog themes differ, so inheritance drifts with context. Fix: an explicit label above each field (First name / Last name, bilingual), hints stating "as on the Abbott account", explicit text/hint/background colours and padding on every view, and givenName/familyName autofill hint strings (no such View constants exist, CI compile-verified) so autofill fills the right box and dark text stays readable on the highlight; the dialog theme also pins textColorSecondary/textColorHint/editTextColor. Audit of other dialog inputs: this was the only programmatic EditText, layout inputs already use the explicit Input style, and the privacy-rationale TextView/ScrollView colours are pinned too.
- **Mechanical gate**: relying on remembering to check has proven ineffective, so CI now enforces it — `UiContrastGateTest` scans sources: every layout EditText must use @style/Input (which pins all three colours) or declare textColor/textColorHint/background individually; the Input style itself must contain all three; any file constructing EditText(...) must call setTextColor/setHintTextColor/setBackground. Missing any one fails CI. The contrast/insets/disabled-state checklist is also written into the android-kotlin custom skill's local overrides so it applies by default when coding.
- **Both imports greyed until owner name confirmed**: while the owner name hash is empty, both the LibreLinkUp Connect button and the LibreView CSV import button are greyed, with the reason stated at each import (confirm the owner name first; importing is disabled until then so readings cannot land in the wrong person's Health Connect). Background polling already holds unconfirmed patients to statistics-only (PatientGate); greying the UI moves the same gate to the entry point instead of letting the user connect or pick a file only to discover nothing can be written.

## 20. v0.4.8 多 patient 共享 (2026-12-21)

### 中文

- **旧行为**：同一 follower 被多个 patient share 时，旧代码只取 connections 列表第一个 patient，其余静默忽略；且 session 缓存后不再刷新列表，新 share 不可见、connectionCount 过期。后果取决于服务端排序：主人排第一则家人数据被忽略（安全但无声），家人排第一则主人自己的数据永不采集、闸门对着家人姓名。不会串写，但会漏采且无提示。
- **新行为**：每轮先重列 connections（多一次请求），逐 patient 拉 graph、逐 patient 过身份闸：只有姓名 hash 与确认主人一致的 patient 写入 Health Connect，其余仅统计丢弃。stats 按 patient 姓名 hash 分桶、log 逐 patient 记录（掩码+hash 标签），UI 在多连接时逐行明示各自状态（复制/仅统计）。已有一名匹配时不再弹窗要求切换主人；无人匹配时才走重新确认弹窗。
- **用量**：单 patient 15 分钟频率由 96 请求/天升至 192（connections+graph），仍远低于登录限流量级，登录本身不增加。

### English

- **Old behaviour**: when several patients shared with one follower, the code fetched only the first connection and silently ignored the rest, and a cached session never refreshed the list, so a newly added share was invisible and the count stale. The outcome depended on server order: owner first meant family data silently ignored; family first meant the owner's own readings were never collected and the gate faced the family member's name. No cross-writing, but silent omission.
- **New behaviour**: each round re-lists connections (one extra request) and fetches and gates every patient separately: only the patient whose name hash matches the confirmed owner writes to Health Connect; the rest are statistics-only with values discarded. Stats are bucketed per patient name hash, log lines are per patient (masked name + hash tag), and with multiple connections the UI lists each patient's state (copied / statistics only). When one patient already matches, no prompt asks to switch owner; the re-confirm dialog appears only when nobody matches.
- **Usage**: single-patient 15-minute polling rises from 96 to 192 requests/day (connections + graph), still far below login rate-limit territory; logins do not increase.
- **CSV 同理（v0.4.8 追加）**：LibreView CSV 姓名 hash 与主人确认不一致时不得写入，重新确认也不能绕过——导入按钮灰掉、仅统计/取消；旧实现 reconfirm 后可写，已改为不可写。理由：确认弹窗的一次点击不该推翻主人姓名闸；主人姓名有误应在姓名 section 刻意修改后再导入。confirmCsvImport 内另有防御性复查。
- **CSV likewise (v0.4.8 addendum)**: a LibreView CSV whose name hash differs from the confirmed owner must not be written, and re-confirmation cannot bypass this — Import is greyed, statistics/cancel only; the old re-confirm-then-write path is removed. Rationale: one dialog tap must not override the owner-name gate; a wrong owner name is changed deliberately in the name section first, then the file imported. confirmCsvImport re-checks defensively.

## 21. v0.4.9 Gemini 审核代码项处置 (2026-12-21)

### 中文

- **分工**：Gemini 服务 Play Store 侧（账号类型/封闭测试/声明表单/Data Safety/声明文案），M 负责代码；声明文案未到前不自拟免责声明/隐私政策/商店文案，商标无关联标注等文案。
- **采纳**：①CSV 导入改流式限长读取（64KB 分片、累计超 20MB 即拒），不再全量 readBytes 后查大小，防大文件 OOM；②EventLog/PollStatus 追加加 @Synchronized，修 UI 与 PollWorker 并发 read-modify-write 丢记录（保留全量至手动删+10 万上限明示，不改存储引擎，ponytail 最小改）；③Release 开 R8 minify（WorkManager/Health Connect consumer rules 覆盖反射面，CI 构建+单测验证）；④work-runtime-ktx 2.9.1→2.12.0；⑤AndroidManifest 显式 dataExtractionRules + fullBackupContent 全排除（allowBackup 本已 false，token/log/stats 不经云备份/换机迁移离开本机）；⑥README 版本行与 versionName 由 CI 机械核对（此前 README 停在 v0.4.7、代码已 v0.4.8）；⑨CI 加 bundleRelease，AAB 与 APK 同为未签名产物、本地同 keystore 签名，APK release 流程不变。
- **Region（⑦）定版 Canada-only（Bill 2026-12-21 12:49，推翻先行重定向方案）**：只连 api-ca.libreview.io，不跟随 region 重定向。理由：家庭用途、账号与数据都在加拿大区；单区使商店文案/隐私政策/审核路径一致，海外审核员用加拿大测试账号即可，多区反而引入未验证的区域时间格式与条款差异。文案明示 Canada endpoint。
- **Dev 菜单（⑧）不锁 DEBUG**：Bill 真机测试与支持 log 依赖 release 包内菜单；风险（打开即默认 mock、真实写入停）已有 HC 页高亮 banner + log 明示 mock-mode 对冲。处置为 README 审核/测试路径说明（连点 7 次、mock 写入/删除、关 toggle 恢复），供提审备注引用。

### English

- **Split**: Gemini owns the Play Store side (account type, closed testing, declaration forms, Data Safety, declaration copy); M owns code. No disclaimer/privacy/store copy is drafted here before that copy arrives; trademark non-affiliation wording likewise waits.
- **Adopted**: (1) CSV import reads streaming with a hard cap (64 KB chunks, reject once cumulative size passes 20 MB) instead of readBytes-then-check, so a huge pick cannot OOM; (2) EventLog/PollStatus appends are @Synchronized, fixing UI-vs-PollWorker read-modify-write record loss (full-until-manual-clear plus the disclosed 100k cap unchanged; no storage-engine swap — ponytail-minimal); (3) R8 minify on for release (WorkManager/Health Connect consumer rules cover the reflection surface; CI build + unit tests verify); (4) work-runtime-ktx 2.9.1 to 2.12.0; (5) explicit dataExtractionRules + fullBackupContent excluding everything (allowBackup was already false; token/log/stats never leave via cloud backup or device transfer); (6) CI mechanically checks the README status line against versionName (README had lagged at v0.4.7 while code was v0.4.8); (9) CI also builds bundleRelease — AAB and APK both unsigned artifacts, signed locally with the same keystore; the APK release flow is unchanged.
- **Region (7) settled Canada-only (Bill 2026-12-21, reversing the redirect draft)**: api-ca.libreview.io only, no region-redirect following. Rationale: family use with accounts and data in the Canada region; one region keeps store copy, privacy policy, and the review path consistent (a Canada test account covers review), while multi-region adds unverified regional timestamp/terms variance. Copy states the Canada endpoint.
- **Dev menu (8) not DEBUG-locked**: on-device testing and support logs depend on the menu in release builds; its risk (opens in mock mode, real writes held) is already countered by the highlighted Health Connect banner and mock-mode log lines. Disposition is the README reviewer/tester path (7 taps, mock write/delete, toggle off to resume) for the review-notes field.

## 22. v0.4.12 每 patient 轮询 toggle + 数字刷新 (2026-12-21)

### 中文

- **需求**（Bill 2026-12-21）：LibreLinkUp collection 每 patient 行加 toggle 是否轮询该病人——同 follower 多 patient 时可停掉某人的轮询（如家人已在自己手机采集，本机不再重复拉取），不必 Disconnect 整个账号。
- **设计**：默认开（现有行为不变）；关 = 每轮仍列 connections（UI 仍显示该 patient 与 paused 状态）但不拉 graph、不写、不计统计；按姓名 hash 持久化 paused 集，不存 patientId 新字段；log 记录 toggle 变更与每轮跳过（掩码+hash 标签）。
- **数字刷新核查**：collection 数字经 refreshStatus→refreshImportStats 渲染；onResume 本就刷新，但切 tab 回来不刷新（setupTabs select 只切可见性）——已修为切 tab 即 refreshStatus。

### English

- **Need** (Bill 2026-12-21): a per-patient polling toggle in the LibreLinkUp collection section, so one shared patient can be paused (e.g. family member collecting on their own phone) without disconnecting the whole follower account.
- **Design**: default on (existing behaviour unchanged); off still lists connections each round (UI shows the patient as paused) but fetches no graph, writes nothing, counts no statistics; the paused set persists by name hash, no new patientId field; toggle changes and per-round skips are logged (masked name + hash tag).
- **Refresh check**: collection numbers render via refreshStatus to refreshImportStats; onResume already refreshed, tab return did not (setupTabs select only toggled visibility) — tab selection now calls refreshStatus.

## 23. v0.4.13 conn 口径统一 + internal publish 文档 (2026-12-21)

### 中文

- **conn 口径**：round log 每行 conn=连接总数（session connectionCount），ok/stats-only/paused/no-hc-permission 同口径，与汇总行一致。此前 ok/stats-only 行用 graphs.size，patient 被 toggle 暂停后数字变小，与汇总 conn 对不上（Bill 2026-12-21 实测 log 发现）。
- **Internal publish**：Play Console 验证通过，走 Internal testing 分发（免 Health 宣言、免封闭测试）；手册 docs/internal-testing.md 双语整章（AAB 上传、测试者邀请、仅加拿大、App access 备注、Weiwei 手机首轮预期）。文档全扫与 v0.4.13 行为对齐（toggle、Canada-only、脱敏、Disconnect、元数据清单）。

### English

- **conn semantics**: every round-log line reports conn= as the total shared-connection count (session connectionCount) — ok, stats-only, paused, and no-hc-permission lines alike — matching the summary line. Previously ok/stats-only lines used graphs.size, which shrinks when a patient is paused by the toggle and disagreed with the summary (spotted in Bill's 2026-12-21 device log).
- **Internal publish**: Play Console verification passed; distribution is Internal testing (no Health declaration, no closed test). Runbook in docs/internal-testing.md, whole-chapter bilingual (AAB upload, tester invites, Canada only, App access notes, first-round expectations on Weiwei's phone). Full docs sweep aligned with v0.4.13 behaviour (toggle, Canada-only, masked logs, Disconnect scope, metadata inventory).

## 24. v0.4.14 log rotation + 排障字段 (2026-12-28)

### 中文

- **起因**：Weiwei 报告下午约 4 点同步暂停后自动补回；log 核查证明 LibreBridge 每轮 ok 写入 HC、GlucoseVault 上游无断档，实为 Google Fit 侧延迟。但核查暴露三盲区：不记最新数据点时间（ok 行分不清上游滞后 vs 本地暂停）、无轮次开始行（无行分不清调度没跑/启动被杀/未连接静默返回）、导出时间戳分钟精度。且全量 copy 约 29 天日志即触 Android clipboard Binder 上限（约 50 万字符）且无异常捕获可能闪退；粘贴转抄链实测截断+garbled。存储侧 SharedPreferences 全量字符串每轮 O(n) 重写。
- **Rotation**：log 改 append-only 分段文件（filesDir/logs/，每 7 天一个文件 log-<bucketStartEpochDay>.txt），新一周自动新文件、追加不重写旧数据；保留期 Optional 可见设置（90 天/1 年默认/2 年），超期整段删除；旧 prefs log 首次使用迁移入分段。PollStatus 只留最近一轮结果，每轮重复摘要行删除（导出每轮 2 行→1 行）。
- **Placement（Bill 2026-12-28 定）**：Optional 用户可见——保留期设置、复制最近 48 小时、分享 log 文件（FileProvider cacheDir/logs，text/plain）；Dev 菜单留复制最近 7 天、复制全部（200K 字符预检+try/catch，超限提示改文件分享）、清空。
- **格式精简+补缺**：round-start 行、未连接 skipped 行、ok/stats-only/no-hc 行加 newestAgeMin（最新点距今分钟）、失败与恢复首轮附 battery/charging/network/standbyBucket/doze 状态后缀、导出时间戳 ISO 带秒+offset、导出头加 log-scope/retention/segments。匿名化不变：掩码姓名/邮箱、hash 标识、无血糖值。
- **用量**：每轮多 1 行 round-start（约 60 字节，96 轮/天约 6KB/天）；分段追加 O(1) 替代 O(n) prefs 重写；请求数不变（192/天单 patient 15 分钟）。

### English

- **Trigger**: Weiwei reported sync pausing around 4 pm then backfilling; log review proved LibreBridge wrote to Health Connect every round and the GlucoseVault upstream had no gap — it was Google Fit-side delay. The review exposed three blind spots: no newest-point age (an ok line cannot tell upstream lag from a local pause), no round-start line (a missing line cannot tell never-scheduled from killed-mid-round from silent not-connected return), and minute-precision export timestamps. Full-log copy also hit the Android clipboard Binder limit (~500k chars) at about 29 days of log with no exception handling (crash risk), the paste-and-relay chain measurably truncated and garbled lines, and SharedPreferences storage rewrote the whole log string every round, O(n).
- **Rotation**: the log is now append-only segment files (filesDir/logs/, one log-<bucketStartEpochDay>.txt per 7 days); a new week starts a new file and appends never rewrite old data. Retention is a user-visible Optional setting (90 days / 1 year default / 2 years); whole expired segments are deleted. The pre-v0.4.14 prefs log migrates into segments on first use. PollStatus keeps only the last outcome; the duplicate per-round summary line is removed (export goes from 2 lines per round to 1).
- **Placement (Bill, 2026-12-28)**: Optional is user-visible — retention setting, copy last 48 hours, share log file (FileProvider over cacheDir/logs, text/plain). The developer menu keeps copy last 7 days, copy full (200k-char pre-check plus try/catch; oversize points to file share), and clear.
- **Format**: round-start lines, skipped not-connected lines, newestAgeMin on ok/stats-only/no-hc lines, battery/charging/network/standbyBucket/doze state suffix on failure and first recovery round, ISO timestamps with seconds and offset, log-scope/retention/segments in the export header. Anonymisation unchanged: masked names/emails, hashed identifiers, never glucose values.
- **Usage**: one extra round-start line per round (~60 bytes, ~6 KB/day at 96 rounds); O(1) segment appends replace O(n) prefs rewrites; request count unchanged (192/day, single patient, 15 min).

> **Performance debt (recorded 2026-12-28, issue #32):** copy/share runs on the IO thread, but `events()` still reads every segment before filtering by time window. With 2-year retention this will slow copy/dev as the log grows. Fix in a future release: skip old segments by segment time before reading (48h/7d copies read only relevant segments). No data-correctness impact.
>
> **性能债（2026-12-28 入册，issue #32）：** copy/share 已走 IO 线程，但 `events()` 仍先读全部 segment 再按时间过滤；2 年保留期下 log 长大后 copy/dev 会变慢。下版修：按 segment 时间先跳过旧段（48h/7d 只读相关段）。不影响数据正确性。
