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
| 2. Self-written Android app, write-only to Health Connect 自写 Android app，只写 Health Connect | Polls LibreLinkUp on the wearer's phone, writes glucose to Health Connect. Fills the Health Connect gap; credentials stay in family code + phone keystore. Depends on phone background execution and on whether the Muse Health Connect connector returns **raw samples** or only hourly aggregates. 在佩戴者手机轮询 LibreLinkUp 并写入 Health Connect。补上 HC 缺环；凭据不出家庭代码与手机 keystore。依赖手机后台执行，以及 Muse 连接器是否返回**原始样本**而非只有小时聚合。 | **[chosen first]** — v0.1 prototype decides. **[先行]** |
| 3. Server-side polling by the family agent 家人 agent 服务端轮询 | Independent of the phone; most reliable archive (SQLite in the agent's workspace). Does not populate Health Connect. 不依赖手机；归档最可靠（agent workspace 内 SQLite）。但不填 Health Connect。 | **[held]** — added if route 2 alone is insufficient. **[保留]** |
| 2+3 hybrid 混合 | Both legs, two follower accounts (one consumer each). Health Connect filled + complete raw archive. 双腿并行，两个 follower 账号。HC 填满 + 原始归档完整。 | **[open]** — decided by v0.1 test. **[待定]** |

Current state: route 2 first. v0.1 writes synthetic data only (last
~3 h, 12 points) on a family phone; then the Muse connector is queried.
Raw `blood_glucose` samples returned → route 2 alone. Hourly
average/min/max only → add route 3. The connector's field table lists
glucose aggregates; sample support cannot be verified without real
records in Health Connect (field names are not validated), hence the
empirical test instead of speculation.

现状：先走路线 2。v0.1 只写合成数据（最近约 3 小时、12 个点）到家人
手机，再查 Muse 连接器。返回原始样本 → 路线 2 单独成立；只有小时
均值/极值 → 加路线 3。连接器字段表只有血糖聚合项；Health Connect 里
没有真实记录时样本支持度无从验证（字段名不校验），故用实测代替猜测。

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

- [open] Connector raw samples vs aggregates only → v0.1 test decides
  route 2 alone vs 2+3. / 连接器原始样本还是只有聚合 → v0.1 实测定路线。
- [open] Wearer's consent + dedicated follower email choice.
  / 佩戴者同意 + 专用 follower 邮箱选定。
- [open] Canadian account `FactoryTimestamp` string format — verify by
  test before relying on parsing (regional formats broke other tools).
  / 加拿大账号 FactoryTimestamp 格式须实测后才可依赖解析。
- [open] Play Console registration (family decision, planned
  2026-12-20) if publishing later; sideload until then.
  / 若日后上架需 Play Console 注册（家人已定 2026-12-20 办理）；此前侧载。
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
