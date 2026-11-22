# E19 TAVERN T1：聊天闭环构建与静态核验

记录时间：2026-11-22。本轮为 T1（聊天闭环）的阶段验收：全量 JVM 检查与 Release 构建，无设备操作。

## 构建产物

- 路径：`build/app/outputs/apk/release/app-release.apk`（构建产物；交付包待分发决策后另行复制）。
- 大小：90,275,345 字节；SHA-256 `c7917a9440cbeceb6ab83451812c2b584dddf477ef8226599f10e6946946f0af`。
- 应用版本：星语 0.42.0，versionCode 43。

## 已执行

1. T1a：角色卡 V3 识别、结构化字段、PNG `tEXt`（chara/ccv3）读取；`CharacterCardTest` 先行复验 12 项全绿（单类运行）。
2. T1b：新表 `role_card_meta`（Room schema 35→36，`RoleCardMetaMigration` 含所有权校验）；备份载荷 v33→v34、schema 33→35→36 的编码/解码与升级链；导入／复制／删除接通。
3. T1c：`ChatLogs` jsonl 编解码；仓库导入（空会话限定、时间戳逐行钳成严格递增）与导出（含开场白与已完成消息）；备份页「酒馆聊天记录」入口；四个错误码文案；导入预览页按 V3 重排。
4. T1d：版本号 0.42.0／code43 与 `verify_apk.py`、`ci/install.ps1` 默认值同步。
5. T1e：[星语×酒馆兼容](../../docs/星语×酒馆兼容.md)边界文档建立并挂导航。
6. 阶段验收构建：`:app:testDebugUnitTest` + `:app:assembleRelease`（-PevidenceStage=E19_TAVERN_T1）——**618 项 JVM（86 个测试类，失败、错误、跳过均为 0）**，Release 构建成功；`verify_apk.py --stage E19_TAVERN_T1` 对 43／0.42.0 判定 `PASS`，见 [apk-audit.json](apk-audit.json)。

## 过程中发现并修复

- `BackupTest` 五处钉住备份载荷／schema 常量的断言（33/35）随格式升级更新为 34/36；「未来版本探测」用例从 34 改为 35；备份表与 Room schema 对照用例补 `36 → BackupSchema.tables` 配对。均为格式升级的机械跟进，无行为变更。

## 尚未验收

- 设备流程：PNG 卡导入、聊天记录导入/导出、备份 v34 往返均在 MuMu 上未实测（本轮无设备操作）；JVM 覆盖编解码与校验逻辑。
- 0.41.0 → 0.42.0 覆盖安装与 schema 35→36 迁移的设备复验未执行。
- 导入预览页的新文案与「酒馆聊天记录」区块的界面复核未做。
