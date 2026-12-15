# 宠物小院覆盖安装

2026-12-16 00:35，星语正式包已通过 USB 覆盖安装在联想小新平板 TB371FC（Android 14，ARM64）。包名 `cn.localfirst.companion`，版本沿用 0.42.0（code 43）。

**联想安全中心弹出「病毒警报」**，应用为星语，标识 `a.gray.BulimiaTGen.f`。[三房间版](../PET_ROOMS/installation.md)也曾出现同名告警。原因尚未确认。没有处理弹窗、变更防护设置或主动启动新版。告警出现后已再次确认新包仍在设备上。

## 构建和安装记录

- `:app:assembleRelease` 成功，用时 7 分 12 秒。已导出 [Room 45 结构](../../app/schemas/com.ai.assistance.operit.data.db.AppDatabase/45.json)。与 [Room 44](../../app/schemas/com.ai.assistance.operit.data.db.AppDatabase/44.json) 相比，宠物表新增合养人关联和索引，另新增小院表。
- 本地文件 `output/xingyu-pet-yard-0.42.0-8e258f17.apk`，共 19,803,548 字节。APK v2 签名证书与设备原包一致，16 KiB 对齐检查通过。资源表包含三张房间图、小猫图集和两张小院图集。
- `adb install -r` 返回 `Success`。安装前设备 APK 的 SHA-256 为 `b658b162737f3d377a9e05031581fe45d9fd5255a7c94384b878cff4d726cc86`。覆盖后设备与本地新包的 SHA-256 均为 `8e258f17b7975381f73921e5ef4ec610529137937005e88d36a03cee896a0184`。签名和摘要用于确认来源及文件一致性，告警原因仍需独立核查。
- 应用 ID、首次安装时间与应用数据目录 inode 均未变化。没有卸载或清空数据。未执行单元或仪器测试，未验证设备上的数据库迁移、备份往返和界面交互。
