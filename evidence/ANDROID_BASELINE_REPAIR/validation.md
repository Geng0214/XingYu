# Android 基线回归

2026-12-11 在 Git `1cbdc8867e69a695b7567ddf9c6ace7f50521133` 对照的基础上逐项定位。初始 10 项失败来自 MuMu Android 15 的全量结果和同环境基线复跑。见[排队发送与语音断句验证](../CHAT_VOICE_FOLLOWUP/validation.md#android-全量失败复现)。

## 十项根因和修复

| 用例 | 根因和修复 |
| --- | --- |
| `mutedWebViewProducesPcmAndHonorsVolumePauseSeekAndResume` | MuMu 的 WebView 110 无法提供音频桥要求的原生静音能力。官方镜像的 WebView 133 通过能力检查后，页面调试显示原夹具对自己的导航返回了 403，Chromium 还会发送图标请求。夹具现在为指定 HTTPS 主页面和图标提供本地响应，从同源 Blob 播放合成 WAV。用例检查实际 PCM、音量、元素静音、20 轮暂停定位与恢复，以及意外请求数量。见 [WebViewFeature.MUTE_AUDIO](https://developer.android.com/reference/androidx/webkit/WebViewFeature#MUTE_AUDIO())。 |
| `savingServiceConfigurationRevokesGrantsUntilExplicitReauthorization` | 保存服务配置会删除现有工具目录，外键级联移除旧授权。用例核对已有授权在保存后消失，再验证旧请求被拒和显式重新授权。 |
| `permissionCenterRevocationDuringRemoteCallRejectsLateDispatcherWrite` | 子协程抛出的预期 `ACCESS` 会取消外层作用域。断言在调用所在的子协程执行，在 `finally` 释放模拟的远程调用，随后检查拒绝写入后的存储。 |
| `realStereoWavDecoderPreservesSamples` | 提取器在流结束时返回的 `-1` 被按位解释为加密标志。音频解码器在成功读到样本后解释标志，把流结束信号传给编解码器。视频解码器的相同判断一并修正。见 [AOSP MediaExtractor](https://android.googlesource.com/platform/frameworks/base/%2B/23d7c700324d6ae9a20ddc89617ccc1846f80fc8/media/jni/android_media_MediaExtractor.cpp#485)。 |
| `realStereoWavSeekDropsPrerollOnWholeFrames` | 从中间定位后读完，同样会触发流结束误判。用例逐帧核对变化的双声道采样，验证起始帧和剩余帧数。 |
| `localRecallConflictReplacementAndReversibleForgettingAreTransactional` | 拼接标题与正文后估算余弦相似度，「今天喝乌龙茶」只得 20 分，低于 22 分阈值。现在分别计算标题、正文并取较高分，正文匹配达到阈值。 |
| `encryptedEditableMemoriesStayScopedFrozenAndExcludedFromCopies` | 重复的角色标记触发了仓库的记忆冲突检查。测试按实际确认流程传入候选 ID，保留后续的加密、作用域、编辑和复制检查。 |
| `preservesEncryptedVersionOneDataAndRejectsBrokenOwnership` | 测试自己登记的迁移只到 35，Room 当前要求到 39。测试与应用共用注册表，从 schema 1～38 构造旧加密库，校验升级末端与归属拒绝。 |
| `schema28And29CipherUpgradePreservesCredentialAndHistoryOrRollsBackBrokenOwner` | 另一份测试迁移清单只到 34。改用同一注册表，验证两种版本的凭据和历史保存，并检查归属失败来自实际校验。 |
| `coldStartAndBackgroundRemovePrivateUiAndDeferPickerResults` | 首次启动的引导在解锁后覆盖导航，原断言直接等待导航标签。用例等待初始化并收起引导，再核对私有导航、挂起的选择器结果和回到前台后的锁定。 |

## 复验环境与命令

使用项目的 Windows 构建入口和 JDK 21。Android 使用独立的 Google APIs Android 16（API 36）模拟器，镜像为 `system-images;android-36;google_apis;x86_64` 第 7 版，WebView 为 `com.google.android.webview` 133.0.6943.137，运行 arm64-v8a 调试包。

在仓库根目录执行以下命令。仪器测试使用已连接的隔离模拟器。

```powershell
./ci/build.ps1 -Tasks @(':app:assembleRelease', ':app:testDebugUnitTest', ':app:connectedDebugAndroidTest') -EvidenceStage ANDROID_BASELINE_REPAIR
./.venv/Scripts/python.exe -B -X utf8 ci/script/verify_apk.py --stage ANDROID_BASELINE_REPAIR
```

WAV 和 WebView 音频使用合成采样。隐私锁用例向应用注入身份验证成功事件，核对界面和前后台生命周期。

## Release 构建

`:app:assembleRelease` 生成星语 0.42.0／code43 APK。包大小为 90,340,885 字节，SHA-256 为 `573591967d6d512f0dfa038737930f2b0309d0d9d7a155312d891d16ab4356ae`。APK v2 签名、16 KB ZIP 对齐、原生库 ELF 对齐和包静态检查均通过。见 [Release APK](../../build/app/outputs/apk/release/app-release.apk) 和 [APK 核验结果](apk-audit.json)。

## 全量 JVM 测试

`:app:testDebugUnitTest` 执行 89 个测试类共 646 项，失败、错误和跳过均为 0。包含排队发送、连续通话断句、标题与正文独立召回的回归检查。见 [JVM 报告](../../build/app/reports/tests/testDebugUnitTest/index.html)。

## 全量 Android 测试

`:app:connectedDebugAndroidTest` 执行 70 项，失败、错误和跳过均为 0。按类名和用例名核对，70 项与初次全量的记录完全一致，原基线失败的 10 项全部通过。见 [Android XML 报告](../../build/app/outputs/verification/android-baseline-repair-full.xml)。
