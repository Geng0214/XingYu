# 排队发送与语音断句验证

2026-12-11 使用项目的 Windows 构建入口和 JDK 21。Android 仪器测试在独立的 MuMu Android 15（API 35）实例中执行。

## 排队发送

- `ChatCoordinatorTest` 17 项通过。覆盖同一私聊前一轮成功完成后提交一次、拒绝跨会话和重复排队、撤回与替换、手动停止、网络失败、模型配置变更及快速锁定后解锁。
- `RoleIsolationAndroidTest` 通过 SQLCipher 验证所选开场白已落库，下一轮请求读取完整的已提交回复段落，且服务版本变化会在新消息入库前拒绝排队请求。

## 语音断句

修正了一块 PCM 同时包含停顿末尾和下一段声音时的录音边界。录音器现在按检测器返回的字节位置结束本轮，只提交到该采样点的内容。

`VoiceConversationTest` 7 项通过，其中断句使用 8 kHz 与 16 kHz 合成 PCM，覆盖只有静音、短促噪声、说话后约一秒停顿、重新发声和断句跨缓冲区。Android 端语音配置加密与音频不落盘用例通过。实体麦克风、蓝牙音频路由和现实噪声环境待验证。

## 构建和回归

- `:app:testDebugUnitTest` 运行 89 个测试类、645 项，失败、错误和跳过均为 0。
- `:app:connectedDebugAndroidTest` 全量运行 70 项，60 项通过。定向重跑 9 项，全部通过，覆盖私聊、世界书、语音数据、工具及隐私策略。
- `:app:assembleRelease` 通过。生成星语 0.42.0／code43 APK，大小 90,340,885 字节，SHA-256 `cd9b69e73c4775b0aaf6428ec7356abe9ccfa7df68b394e71c42a53687934186`。APK v2 签名、16 KB 对齐及静态包检查均通过。见 [APK 核验结果](apk-audit.json)。
- JVM 请求内容与顺序的回归通过。SillyTavern 上游请求实录与界面大字号、TalkBack 仍待复验。

## Android 全量失败复现

用同一 MuMu 实例从 Git `1cbdc8867e69a695b7567ddf9c6ace7f50521133` 的源码快照重新构建，并重跑全部 10 个失败用例。用例名和初始错误均与本轮全量结果一致。

| 用例组 | 数量 | 观察结果 |
| --- | ---: | --- |
| B 站 WebView 音频 | 1 | 该实例的 WebView 110 启动桥接时报告 `BILI_AUDIO_UNAVAILABLE`。相关能力见 [Android WebViewFeature](https://developer.android.com/reference/androidx/webkit/WebViewFeature#MUTE_AUDIO())。 |
| 扩展授权 | 2 | 保存服务后的授权记录断言收到空值。进行中撤权的用例抛出 `ToolFailure: ACCESS`。 |
| 媒体解码 | 2 | 双声道 WAV 播放与定位用例均报 `MUSIC_FORMAT`。 |
| 长期记忆 | 2 | 本机召回结果为 `no_match`。另一用例保存时发生 `MEMORY_CONFLICT`。 |
| 历史数据库迁移 | 2 | 加密迁移的测试构建器缺少到当前 schema 39 的完整迁移链。 |
| 隐私锁界面 | 1 | 测试注入解锁结果后，界面等待断言未满足。 |
