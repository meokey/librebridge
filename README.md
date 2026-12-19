# LibreBridge

Bridge FreeStyle Libre glucose data into Android Health Connect — write-only,
least-privilege, no third-party cloud in between.

把 FreeStyle Libre 血糖数据写入 Android Health Connect——只写、最小权限、
不经第三方云中转。

> **Status / 状态**: v0.2. Consent gate with a full data-pathway
> explanation, beautified UI, and a hidden developer menu (tap the
> version label 7 times) that imports obviously-fake mock data
> (888/777/666 mg/dL) through the same parse → map → write pipeline
> real LibreLinkUp data will use — so the app can be reviewed and
> tested without a LibreLinkUp account. Still no network and no
> LibreLinkUp connection yet; real polling arrives in a later version.
> The v0.1 test settled the architecture: the Muse Health Connect
> connector has no blood-glucose permission item, so this app is the
> Health Connect leg of a 2+3 design (see design doc).
>
> v0.2：同意门 + 完整数据通路说明、界面美化、隐藏开发者菜单（版本处
> 连点 7 次）导入一眼假 mock 数据（888/777/666 mg/dL），走与真实
> LibreLinkUp 数据相同的解析 → 映射 → 写管线——无账号也可审核测试。
> 仍无网络、未接 LibreLinkUp，真实轮询在后续版本。v0.1 实测已定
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

- Declares exactly one permission: `android.permission.health.WRITE_BLOOD_GLUCOSE`.
  It cannot read any health data. / 只声明一个权限：写血糖。读不了任何健康数据。
- Declares **no INTERNET permission** (until a version actually polls)
  — nothing leaves the device. / 不声明网络权限（直到真正轮询的版本），
  数据不出手机。
- Mock records are labelled as such (`manufacturer="LibreBridge"`,
  `model="mock"`, `mock:` id prefix), never attributed to a real sensor,
  and deletable without touching real records.
  / Mock 记录如实标注，绝不冒充真实传感器，删除不碰真实记录。
- Access can be revoked anytime in Health Connect settings, where
  records this app wrote can also be deleted.
  / 可随时在 Health Connect 设置里撤销授权并删除本 app 写过的记录。

## Test procedure (v0.2) / 测试步骤

1. Download the APK from [Releases](../../releases) and install it.
   Note: Advanced Protection (account-level, on any signed-in Google
   account) blocks sideloading; the Play internal-testing track is the
   long-term distribution path.
   从 Releases 下载 APK 安装。注意：Advanced Protection（任一登录
   账号的账号级注册）拦截侧载；长期分发走 Play internal 轨。
2. Open LibreBridge, read the data-pathway explanation, tap
   **I understand — continue**.
   打开 LibreBridge，读数据通路说明，点「我已了解，继续」。
3. Tap **Grant write permission** and approve in the Health Connect
   sheet (only "write blood glucose" is requested).
   点「授予写入权限」，在弹窗中批准（只申请写血糖一项）。
4. Tap the version label 7 times to open the developer menu, then
   **Import mock data**. 12 records (888/777/666 mg/dL) appear in
   Health Connect → Blood glucose, attributed to LibreBridge/mock.
   版本处连点 7 次打开开发者菜单，点「导入 mock 数据」。Health
   Connect → 血糖 出现 12 条记录（888/777/666 mg/dL），归属
   LibreBridge/mock。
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

- v0.1: synthetic-data prototype — verified write-only Health Connect
  access on Android 17; Muse connector has no glucose permission item.
  / 合成数据原型——验证只写 HC；Muse 连接器无血糖权限项。
- v0.2.1 (this release): edge-to-edge insets + half-screen copy.
  / insets 修复 + 半屏文案（本版）。
- v0.2: consent gate + pathway explanation, developer
  menu with mock pipeline import. / 同意门 + 通路说明、开发者菜单
  mock 管线导入。
- Next: LibreLinkUp follower polling on-device, 15-minute cadence,
  deterministic `clientRecordId` upserts, CSV backfill for history
  older than the ~12 h graph window. Server-side archive polling (the
  "+3" leg) is a separate transitional piece, not part of this app.
  / 下一步：手机端 LibreLinkUp follower 轮询、15 分钟节奏、确定性
  ID 覆盖更新、CSV 回填。服务端归档轮询（「+3」腿）是独立的过渡件，
  不属于本 app。

## License / 许可

MIT. Not affiliated with Abbott; FreeStyle Libre is a trademark of Abbott.
MIT 许可。与 Abbott 无关联；FreeStyle Libre 为 Abbott 商标。

Official reference / 官方说明: Abbott, "What is the LibreLinkUp App?" — https://www.freestyle.abbott/en-ca/support/what-is-the-librelinkup-app.html
Abbott, "How LibreLinkUp App Works" — https://www.freestyle.abbott/en-ca/support/how-does-the-librelinkup-app-work.html
