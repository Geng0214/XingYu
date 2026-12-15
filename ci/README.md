# CI 脚本索引

本目录的脚本分为构建/交付、APK 与界面核验、数据库迁移核验、宿主协议测试四类。除特别说明外，均在仓库根目录执行；Python 脚本使用项目 `.venv`。宿主 SQLite 检查不等于 Android SQLCipher 或真机验收，结果不能替代 `androidTest` 与设备记录。

## 构建与交付

| 入口 | 用途 |
| --- | --- |
| [build.ps1](build.ps1) | 构建入口；可指定 `-EvidenceStage` 将结果写入 `evidence/<stage>/`。 |
| [install.ps1](install.ps1) | 安装当前交付包到设备，并移除同应用的调试包。 |
| [script/verify_apk.py](script/verify_apk.py) | 读取实际 APK 与合并 Manifest，核对版本、权限、导出组件、原生库与 16 KB 对齐；默认写入 `evidence/E19_UI_POLISH/apk-audit.json`。只做静态核验。 |
| [script/package_delivery.py](script/package_delivery.py) | 打包源码与 `delivery.json`；当前版本断言冻结在 0.39.0，重出源码包前需整体同步（见[项目清理计划](../docs/项目清理计划.md) Phase 3）。 |
| [script/generate_notices.mjs](script/generate_notices.mjs) | 汇总第三方许可证，生成 `THIRD-PARTY-NOTICES.md` 与 APK 内资产。 |

## USB 隔离验收

[验收用 Gradle 初始化脚本](script/usb-check.gradle)仅对本次调用设置 Debug 应用 ID 后缀 `.usbcheck`，同时加入[用于加密存档走查的测试](usbcheck/UsbArchiveSmokeTest.kt)。在已配置 Android 和 Godot 的开发环境运行以下命令。

```text
./gradlew.bat --init-script ci/script/usb-check.gradle :app:assembleDebug :app:assembleDebugAndroidTest
```

两份 APK 在常规 Debug 构建目录生成。安装前用 `aapt2 dump badging` 核对应用 ID 和测试目标。应用包为 `cn.localfirst.companion.usbcheck`，测试包为 `cn.localfirst.companion.usbcheck.test`。首次验收需核对目标设备和这两个包的既有安装、保留数据状态。日常 Debug 构建不传该初始化脚本。

设备测试类 `com.ai.assistance.operit.UsbArchiveSmokeTest` 使用虚构的角色、消息和保留域名，独立写入验收包并重新打开加密数据库。用例在界面走查前执行，走查时可直接打开「雨禾」。结束时移除本次创建的两份验收包。历史结果与场景见[星语 USB 走查](../evidence/E22_AIYU_USB/validation.md)。

`cancelPersonaPreviewLeavesNoRoleOrBatch` 在隔离包中用缓存文件 URI 模拟选择结果，经 ViewModel 打开并取消预览，再核对加密数据库。系统文件选择器授权、点按取消及返回键需按[人设验收步骤](../docs/当前计划.md#人设识别与预览)另行走查。

## 数据库与备份迁移

这些脚本在宿主 SQLite 上执行源码里的 DDL／DAO SQL，并核对备份格式与作用域；不执行 Android SQLCipher。

- `script/verify_worldbook_migration.py`
- `script/verify_relationship_migration.py`
- `script/verify_attachment_migration.py`
- `script/verify_material_migration.py`
- `script/verify_sticker_migration.py`
- `script/verify_image_generation_migration.py`
- `script/verify_reading_migration.py`
- `script/verify_memory_migration.py`
- `script/verify_memory_source_migration.py`
- `script/verify_memory_recall_migration.py`
- `script/verify_diary_migration.py`
- `script/verify_environment_migration.py`
- `script/verify_planner_migration.py`
- `script/verify_proactive_migration.py`
- `script/verify_speech_migration.py`
- `script/verify_activity_migration.py`
- `script/verify_music_migration.py`
- `script/verify_video_migration.py`
- `script/verify_bilibili_migration.py`
- `script/verify_group_migration.py`
- [宠物家园迁移](../app/src/androidTest/java/com/ai/assistance/operit/MigrationAndroidTest.kt)检查旧家园与事件表的清除、宠物表初始状态和聊天保留。
- `script/verify_persona_migration.py`
- `script/verify_play_migration.py`
- [script/verify_aiyu_migration.py](script/verify_aiyu_migration.py) 用内存 SQLite 执行 40→41 的 Kotlin 迁移语句，对照 Room 新建库的列、索引和外键，并检查动态参与者、回复树、导入批次、媒体事件、统计查询与旧数据保留。运行 `./.venv/Scripts/python.exe ci/script/verify_aiyu_migration.py`。

结构查询与作用域检查：`script/verify_extension_sql.py`、`script/verify_library_sql.py`、`script/verify_messenger_sql.py`、`script/verify_role_sql.py`、`script/verify_toolpkg_sql.py`。

## 界面与宿主测试

| 脚本 | 用途 |
| --- | --- |
| [script/verify_apk.py](script/verify_apk.py) | 校验三张房间图和领养图集、后台服务清单与原生库。旧院子资源包不得进入 APK。 |
| [script/prepare_quickjs_test.py](script/prepare_quickjs_test.py) | 下载并校验固定版本的 Windows QuickJS CLI，供宿主适配测试；不进入 APK。 |
| [script/bilibili_audio_test.cjs](script/bilibili_audio_test.cjs) | 在宿主 VM 运行 B 站音频桥脚本；不模拟 Android 音频路由。E5_WEB_AUDIO_BRIDGE 与 E6_ADVENTURE 证据按名引用。 |

## 常用命令

```powershell
# 构建（可附阶段名）
./ci/build.ps1 -EvidenceStage E19_UI_POLISH

# 安装当前交付包
./ci/install.ps1

# APK 静态核验
.venv/Scripts/python.exe ci/script/verify_apk.py --stage E19_UI_POLISH

# 宿主迁移核验（示例）
.venv/Scripts/python.exe ci/script/verify_worldbook_migration.py

# 许可证与 B 站宿主测试
node ci/script/generate_notices.mjs E19_UI_POLISH
node --test ci/script/bilibili_audio_test.cjs
```
