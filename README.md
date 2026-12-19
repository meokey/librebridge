# LibreBridge

Bridge FreeStyle Libre glucose data into Android Health Connect — write-only,
least-privilege, no third-party cloud in between.

把 FreeStyle Libre 血糖数据写入 Android Health Connect——只写、最小权限、
不经第三方云中转。

> **Status / 状态**: v0.1 prototype. Synthetic data only; no LibreLinkUp
> connection yet. The prototype verifies one thing end to end: a sideloaded
> write-only app writes `BloodGlucoseRecord`s to Health Connect on
> Android 17, and the records are readable afterwards (raw samples, not only
> hourly aggregates) by the wearer's family Muse agent via its Health
> Connect connector. That result decides the architecture (see design doc).
>
> v0.1 原型，仅合成数据，尚未接 LibreLinkUp。它端到端验证一件事：
> 侧载的只写 app 能在 Android 17 上把 `BloodGlucoseRecord` 写进
> Health Connect，且写后能被佩戴者家人的 Muse agent 经 Health Connect
> 连接器读到原始样本（而非只有小时聚合）。结果决定后续架构（见设计文档）。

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

- Declares exactly one permission: `android.permission.health.WRITE_BLOOD_GLUCOSE`.
  It cannot read any health data. / 只声明一个权限：写血糖。读不了任何健康数据。
- v0.1 declares **no INTERNET permission** — nothing leaves the device.
  / v0.1 不声明网络权限，数据不出手机。
- Synthetic records are labelled as such (`manufacturer="LibreBridge
  prototype"`, `model="synthetic"`), never attributed to a real sensor.
  / 合成记录如实标注，绝不冒充真实传感器。
- One-tap **Delete my records** removes everything this app wrote; access
  can also be revoked anytime in Health Connect settings.
  / 一键删除本 app 写入的全部记录；也可随时在 Health Connect 设置里撤销授权。

## Test procedure (v0.1) / 测试步骤

1. Download the APK from [Releases](../../releases) and install it
   (allow installs from your browser/files app when Android asks).
   从 Releases 下载 APK 安装（Android 询问时允许该来源安装）。
2. Open LibreBridge. Status should read "Health Connect: available /
   Write permission: not granted yet".
   打开 LibreBridge，状态应显示 Health Connect 可用、写权限未授予。
3. Tap **Grant write permission** and approve in the Health Connect sheet.
   点「Grant write permission」，在 Health Connect 弹窗中批准。
4. Tap **Write synthetic 3h**. It writes 12 points (15-minute spacing,
   last ~3 hours ending ~15 minutes ago, 90–180 mg/dL). Tapping again
   upserts the same records — no duplicates.
   点「Write synthetic 3h」，写入 12 个点（15 分钟间隔、最近约 3 小时、
   90–180 mg/dL）。重复点是覆盖更新，不产生重复记录。
5. Tell your Muse agent it is done; it queries the Health Connect
   connector for raw `blood_glucose` samples vs hourly aggregates.
   告诉你的 Muse agent 已完成，由它查询连接器核对原始样本。
6. Afterwards tap **Delete my records** once to remove all synthetic data.
   测完点一次「Delete my records」清除全部合成数据。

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

- v0.1: synthetic-data prototype (this release). / 合成数据原型（本版）。
- v0.2 (pending v0.1 result): LibreLinkUp follower polling on-device,
  15-minute cadence, deterministic `clientRecordId` upserts, CSV backfill
  for history older than the ~12 h graph window.
  v0.2（待 v0.1 结果）：手机端 LibreLinkUp follower 轮询、15 分钟节奏、
  确定性 ID 覆盖更新、CSV 回填 12 小时窗口之前的历史。
- Maybe: server-side archive polling as a second leg if the connector
  only exposes aggregates. / 若连接器只有聚合数据，再加服务端归档轮询。

## License / 许可

MIT. Not affiliated with Abbott; FreeStyle Libre is a trademark of Abbott.
MIT 许可。与 Abbott 无关联；FreeStyle Libre 为 Abbott 商标。
