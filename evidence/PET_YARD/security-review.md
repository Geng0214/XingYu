# 星语 Android 安装告警排查

2026-12-16 对联想小新平板 TB371FC 和现有安装包做了只读检查。**同一检测名在多个版本上反复出现，疑似误报，尚未经厂商确认。** 已核对的文件没有发现被替换的迹象。安装时触发和运行时实际发生恶意行为是两个需要分别取证的问题。

## 告警来自哪里

- 平板运行 Android 14、ZUI 16.0.474，安全中心包名 `com.zui.safecenter`，版本 9.0.01.0184。上次安装后，前台的联想安全中心弹窗指向星语，标识为 `a.gray.BulimiaTGen.f`。见[安装记录](installation.md)。
- 读取了该设备安全中心随包提供的 `assets/privacy_policy.htm`。2023-06-20 更新的隐私政策在第三方信息表中列出腾讯提供病毒查杀服务，所列信息包括应用名称、包名、版本、签名 MD5、文件大小与机型。该声明可用于确定复核渠道，但不能指出这次命中了哪条规则。可用日志中也没有得到具体命中位置。
- 公开资料中没有找到腾讯或联想对这个完整标识的判定规则。现有证据不足以区分对应用身份的标记、对共用代码的判定或其他原因。不能据此断言 USB 安装、证书、权限或某个库触发了告警。

## 哪些版本报过

| 日期和版本 | APK SHA-256 前 8 位 | 有助于判断的事实 |
| --- | --- | --- |
| 12 月 12 日 [聊天改版](../E20_STAR_CHAT/validation.md) | `78fa8355` | 已报同名警报。[当时的 APK 清单](../E20_STAR_CHAT/apk-audit.json)没有悬浮窗权限。 |
| 12 月 13 日 [应用管理入口](../E23_INBOX_RELEASE/validation.md) | `63d22c44`、`ba4bd6e2` | 两个不同安装包均有记录。右滑版在手动启动前就收到警报。 |
| 12 月 15 日 [雨窗](../E24_RAIN_PET_USB/validation.md) | `5e7241b2` | 含旧家园引擎和悬浮窗权限。 |
| 12 月 15 日 [三房间](../PET_ROOMS/installation.md) | `b658b162` | 已移除旧家园引擎，仍报同名警报。 |
| 12 月 16 日 [小院](installation.md) | `8e258f17` | 同名警报。安装后未由排查人员启动应用。 |

这六个包的内容摘要不同。最早有记录的告警早于小院改动，悬浮窗权限和旧家园引擎也都不是出现该标识的必要条件。上表依据历次安装记录和本次留存包检查整理，本轮没有重复安装。

## 本次核对的范围

1. **文件来源**。设备上的 `base.apk` 与本地 `output/xingyu-pet-yard-0.42.0-8e258f17.apk` 的 SHA-256 同为 `8e258f17b7975381f73921e5ef4ec610529137937005e88d36a03cee896a0184`。文件大小 19,803,548 字节。[Android apksigner](https://developer.android.com/tools/apksigner?hl=zh-cn) 验证 v2 签名有效。留存的四个 0.42.0 正式包签名证书 SHA-256 均为 `6cff6a5754bbd1fc21f2fcd2a6d8461cc43ccbc0a42327a6a33a114a062d5dd9`。这些结果支持设备文件与本次构建一致，无法证明签名前的所有代码安全。
2. **安装包内容**。检查 189 个条目，没有重名条目。唯一的 `classes.dex` 和三份 Android 原生库均与本次 Release 的构建中间产物一致。排除两份构建生成的 dexopt 配置，23 份应用 assets 全部与项目文件逐字节摘要相同。未发现嵌套 APK 或额外 DEX。三份 Android 原生库与 12 月 12 日的检查记录一致。
3. **第三方文件**。从公开仓库读取下表四份发行文件并计算 SHA-256，均与本地缓存一致。APK 中的 SQLCipher 和 AndroidX 图形库、协程的 `DebugProbesKt.bin` 及 Jansi 的六个 Windows/macOS 文件均与对应发行包内文件一致。[Jansi](https://fusesource.github.io/jansi/) 是控制台库。五个留存的 APK 中均有相同的六个资源，未在应用代码中发现加载这些桌面库的调用。
4. **脚本运行时**。从 [QuickJS 官方](https://bellard.org/quickjs/) 取得 2026-06-04 源码压缩包，在内存中对比了项目[清单](../../third_party/quickjs/source-lock.json)的 17 份文件，内容均一致。另查看了项目自有的 [JNI 接口](../../app/src/main/cpp/quickjs_jni.cpp)、[脚本执行](../../app/src/main/java/com/ai/assistance/operit/core/tools/javascript/QuickJsRunner.kt)和[插件读取](../../app/src/main/java/com/ai/assistance/operit/data/db/ToolPkgRepository.kt)。插件可执行导入的 JavaScript，执行前检查已有授权及包内容摘要。摘要匹配并不代表第三方插件可信。参见 [Android 关于动态加载代码的风险说明](https://developer.android.com/privacy-and-security/risks/dynamic-code-loading?hl=zh-cn)。
5. **权限和行为**。正式包只有主界面向其他应用导出。两个开机接收器用于恢复日程和定时消息，另有一个主动消息任务服务，三者均不导出。未声明读取短信、通讯录、无障碍服务或安装其他 APK 的权限。未发现应用源码直接调用系统命令、动态加载外部 DEX 或自动安装其他应用。核查时设备的 AppOps 显示允许桌宠悬浮窗，麦克风和通知为忽略。悬浮窗属于 [Android 特殊权限](https://developer.android.com/guide/topics/permissions/overview?hl=zh-cn)，本轮没有修改任何授权。

| 公开发行文件 | SHA-256 |
| --- | --- |
| [Jansi 2.4.2](https://central.sonatype.com/artifact/org.fusesource.jansi/jansi/2.4.2) | `0b7b8b003a90ea491579b62f5118828e45112914c65589b00faa49d6ec785839` |
| [AndroidX graphics-path 1.0.1](https://dl.google.com/dl/android/maven2/androidx/graphics/graphics-path/1.0.1/graphics-path-1.0.1.aar) | `8ca4032b6d79b351f0b59ad4b580eddbb9423e1652f7c958830687f1eee2ec03` |
| [SQLCipher Android 4.10.0](https://central.sonatype.com/artifact/net.zetetic/sqlcipher-android/4.10.0) | `cc60b1a40d023bec06a1e56740db7172d2516668570140cd9de00ca90f84cd9f` |
| [kotlinx-coroutines-core-jvm 1.10.2](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.10.2/) | `5ca175b38df331fd64155b35cd8cae1251fa9ee369709b36d42e0a288ccce3fd` |

## 结论边界与复核

本轮没有重新安装、改包、变更签名、修改防护、读取私人聊天或上传样本。未逐条分析整份 DEX，没有执行动态沙箱、联网行为监测或独立多引擎扫描。无法排除未检查的代码、依赖、已导入插件或运行时行为存在问题。

可将[复核申请草稿](review-request.md)提交给[腾讯手机管家](https://m.qq.com/complaint/)，或经[联想平板官方支持](https://www.lenovo.com.cn/wiki/article-49433.html)要求查明命中对象。复核前保留系统防护，不添加信任。未对外发送申请。
