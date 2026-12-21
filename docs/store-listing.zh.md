标题：LibreBridge：血糖同步工具
简短说明：只写型 FreeStyle Libre 至 Health Connect 血糖同步工具，无广告无追踪。

重要提示：LibreBridge 不是医疗设备，不用于诊断、治疗、治愈或预防任何疾病。本应用不提供实时高低血糖警报、用药剂量建议或临床指导。有关医疗建议、诊断或治疗，请务必咨询合格的医疗专业人员，并继续按照医生指导使用官方 FreeStyle Libre 应用及血糖仪。

LibreBridge 只补一个缺口：官方 FreeStyle Libre 应用不会将血糖读数同步到 Android Health Connect。LibreBridge 将血糖读数直接写入您本机的 Health Connect，仅限写入、最小权限、无任何开发者中间服务器。

核心功能
• LibreLinkUp 关注者同步（仅限加拿大区）：使用佩戴者邀请的专用 LibreLinkUp 关注者账号登录一次（直连雅培加拿大接口 api-ca.libreview.io），支持每 15、30 或 60 分钟后台检查一次。每个共享 patient 有轮询开关；暂停的 patient 仍列出但不拉取。
• LibreView CSV 导入：通过 Android 系统文件选择器手动补全历史记录或修补缺口，仅在内存中读取您选中的单个文件，不留存副本。
• 自动去重：两种来源使用统一的确定性记录 ID，重叠的定时同步与 CSV 导入会自动更新同一条记录，避免重复。
• 机主姓名核验门：只需确认一次机主姓名（本地仅保存单向 SHA-256 哈希和脱敏标签），防止误将他人的共享数据写入当前手机的 Health Connect。

隐私与最小权限
• 仅限写入健康权限：仅申请 WRITE_BLOOD_GLUCOSE，无法读取 Health Connect 中的任何数据。
• 无开发者服务器、无广告、无统计分析：读数仅在本机内存中处理并写入 Health Connect，绝不存储在应用自身或发送到开发者处。本地仅保留经 Keystore 加密的会话令牌与邮箱、机主姓名哈希与脱敏标签、同步/覆盖统计，以及匿名化日志（仅含脱敏姓名/邮箱与哈希标识，绝不含血糖数值）。
• 本地加密安全：绝不保存密码；本地仅使用 Android Keystore 中的 AES-256-GCM 密钥加密保存会话令牌与邮箱，且禁用云备份。
• 完全由您掌控：随时点击“断开连接”即可清除本地凭据并停止同步（机主姓名哈希、统计与日志保留至您清除应用数据或卸载）；也可在系统设置 → Health Connect 中随时撤销授权或删除记录。

使用要求
• 需具备外部 FreeStyle Libre / LibreLinkUp 关注者账号（实时同步目前仅支持加拿大区），或一份 LibreView CSV 导出文件。
• 设备需支持并可用 Android Health Connect。
• 网络权限仅用于在您主动连接时通过 HTTPS 访问雅培云获取共享读数。

非关联声明与商标提示
LibreBridge 是基于 MIT 许可发布的独立开源工具，与 Abbott（雅培）无任何关联，也未获得其背书或赞助。FreeStyle Libre、LibreLinkUp 和 LibreView 均为 Abbott 的商标。

隐私政策：https://meokey.github.io/librebridge/privacy-policy.html
支持与联系：appcarecentral@gmail.com
