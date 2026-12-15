# 宠物家园覆盖安装

2026-12-15 23:33，联想小新 Pad Pro 12.7（TB371FC，Android 14，ARM64）经 USB 覆盖安装星语。包名 `cn.localfirst.companion`，沿用 0.42.0（code 43）。

**联想安全中心弹出「病毒警报」**，显示标识 `a.gray.BulimiaTGen.f`。[上一版也有同名警报](../E24_RAIN_PET_USB/validation.md)。本次未点击卸载或信任，未改动防护设置。后续观察到设备回到启动器，星语仍已安装。告警原因未确认，签名和摘要只用于核对文件来源与一致性。

## 文件和设备记录

- 首次构建发现前台还引用已删除的 `checkPet`，移除该轮询后 `:app:assembleRelease` 成功。未运行单元测试或仪器测试。
- 本机文件 `output/xingyu-pet-rooms-0.42.0-b658b162.apk`，共 19,743,072 字节。已核对 v2 签名证书与旧包相同，16 KiB 对齐检查通过，资源表包含三张房间图和小猫图集。
- 执行 `adb install -r` 返回 `Success`。覆盖前设备 APK 的 SHA-256 为 `5e7241b27a6407bfbf792f9d5acb1aa94872ffff1fcc173f1374fc676bf26595`。覆盖后设备文件和本地正式包的 SHA-256 均为 `b658b162737f3d377a9e05031581fe45d9fd5255a7c94384b878cff4d726cc86`。
- 应用 UID、首次安装时间与应用数据目录的 inode 均未变化。没有卸载或清空应用数据。
- [Room 44](../../app/schemas/com.ai.assistance.operit.data.db.AppDatabase/44.json) 相比 43 移除 `home_world` 与 `home_events`，新增 `pet_space`，其他 51 张表的建表语句相同。未主动启动新版，未验证实机迁移、历史聊天内容和宠物界面。
