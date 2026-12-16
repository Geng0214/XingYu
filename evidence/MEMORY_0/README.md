# 本机长期记忆 · 阶段 0 技术核查

[计划书](../../docs/本机长期记忆计划书.md) · [当前计划](../../docs/当前计划.md)

2026-12-17。检查基于本地工作区，HEAD 为 `ba4662d`，含未提交改动。应用 0.42.0/code 43，Room 47，备份格式 43。阶段 0 基线验收通过。未使用用户真实聊天或调用云端模型。

## 结论与实施边界

| 检查项 | 源码证据 | 实施要求 |
|---|---|---|
| 引擎 | [应用依赖](../../app/build.gradle.kts) 指定 SQLCipher 4.10.0、API 26–36 和 arm64-v8a。本地依赖含 ENABLE_FTS5、unicode61、trigram 字符串 | 用应用实际引擎验证建表、查询和删除。采用已确认的本机单字、双字影子列 |
| 消息 | [AppDatabase](../../app/src/main/java/com/ai/assistance/operit/data/db/AppDatabase.kt) 的 history 查询按时间与 ID 排序，未限制条数 | 原文仅存 companion.db。窗口分页保持同时间戳顺序，附件随选中消息加载。切换前比较新旧请求内容 |
| 生命周期 | [RoleRepository](../../app/src/main/java/com/ai/assistance/operit/data/db/RoleRepository.kt) 负责导入、重试载荷、单条与会话删除。[ChatCoordinator](../../app/src/main/java/com/ai/assistance/operit/api/chat/ChatCoordinator.kt) 负责准备、流式更新和完成 | 只索引已完成、可见消息。核对中断、重试、引文和删除。未找到独立的私聊分支或任意正文编辑入口，不假设已支持 |
| 快照 | [PrivateChatContexts](../../app/src/main/java/com/ai/assistance/operit/api/chat/PrivateChatContexts.kt) 有手动与自动摘要及事务提交 | 按空间、角色、会话和代次持久化。自动摘要失败不换代。手动重置需明确入口，手动摘要不等于重置。文件读写不占用消息写事务 |
| 记忆 | [MemoryDao](../../app/src/main/java/com/ai/assistance/operit/data/db/MemoryDao.kt) 与 [Memories](../../app/src/main/java/com/ai/assistance/operit/data/model/Memories.kt) 已有校验、来源、冲突及遗忘状态 | 每角色最多 64 × 2,000 字符正文，分别核对事实表与核心笔记。未入选的条目仍可追溯。导出核对后保留一个版本周期只读迁移快照 |
| 注入 | [RequestContext](../../app/src/main/java/com/ai/assistance/operit/api/chat/RequestContext.kt) 总限额 64,000 字符，记忆 4,000 字符。关系之后、环境之前插入记忆 | 同时覆盖私聊、追问、三种预览、定时与主动请求及本地客户端。保持原始模式、关系与世界书规则。工具循环按实际请求次数计量 |
| 费用 | [TokenUsage](../../app/src/main/java/com/ai/assistance/operit/api/chat/llmprovider/TokenUsage.kt) 解析整次输入、输出与缓存。未发现通用精确本机计数器 | 单列发送前估算与服务返回值。相同合成语料比较开启和关闭记忆的请求。无服务用量时不报零费用 |
| 事件 | [Planner](../../app/src/main/java/com/ai/assistance/operit/data/model/Planner.kt) 禁止纪念日填写 seriesId 和启用 careEnabled | 独立事件系列关联日历 ID，日历分享和主动祝福分别授权。先验收历年原文，再接主动发送 |
| 备份 | [BackupFormat](../../app/src/main/java/com/ai/assistance/operit/data/backup/BackupFormat.kt) 有 32 MiB、全包 100,000 行和整包内存限制。[BackupValidation](../../app/src/main/java/com/ai/assistance/operit/data/backup/BackupValidation.kt) 限制角色记忆数 | 升级导出与恢复后才切换数据源。应用私有文件随卸载清除，保留自选本机每日备份。SAF 主动导出明确区分加密包与明文 |

## 既有报告核对

工作区已有的 `build/app/test-results/testReleaseUnitTest/` 报告时间为 2026-12-16 17:08 UTC。8 个套件共 97 项，XML 记录失败、错误、跳过均为 0。报告没有绑定当前工作区内容，不能视为本次验收结果。

- BackupTest 的 51 项中，importingOlderPrivateChatsKeepsTheirMessagesInOneContactThread 核对了旧私聊合并后消息和旧开场白仍在同一联系人下。[用例](../../app/src/test/java/com/ai/assistance/operit/BackupTest.kt)与 RoleRepository.createChat 的复用行为一致。打开已有联系人不会产生新 chatId，快照必须另存会话代次。
- PlannerTest、PlannerCalendarTest、LifePlannerTest 和 PlannerIconTest 共 28 项，涉及首个纪念日、闰日、农历和分享权限。未覆盖跨年经历检索或独立祝福授权。
- DiaryTest、ProactiveContactTest 和 ProactiveMessagesTest 共 18 项。没有当前记忆快照、迁移和 SQLCipher 中文 FTS5 的运行证据。M2 的 RequestContextTest 报告只有 2026-09-19 的一项，不作为当前基线。

## 运行验证结果

| 验证 | 已有入口或待补用例 | 状态 |
|---|---|---|
| 旧记忆对照 | MemoryTest、MemoryExtractionTest、MemoryAndroidTest | 单元 15、设备 3 通过。旧冻结请求用例不能证明跨请求冻结 |
| 备份与迁移 | BackupTest、DailyBackupsTest、BackupAndroidTest、MigrationAndroidTest | 单元 52、设备 6 通过，含旧版升级与事务中断 |
| 计量与上下文 | ModelUsageTest、RequestContextTest、PrivateChatContextTest、ChatCoordinatorTest、GroupRequestContextTest | 单元 48 通过，未实测 API 费用 |
| 引擎 | 临时 MemoryEngineProbe.fts5 在随机密钥与临时 Room 库中以 unicode61 建立 FTS5 双列虚表。手填单字及相邻双字，分别查询雪、生日、纪念日，再删除并查雪 | 设备 1 通过。只验证引擎，未验证产品分词逻辑 |
| 日历 | PlannerCalendarTest、PlannerTest、LifePlannerTest、PlannerAndroidTest | 单元 25、设备 2 通过 |

通过 ci/build.ps1 执行 :app:testDebugUnitTest 指定上述 12 个套件，140 项均通过。:app:connectedDebugAndroidTest 指定上述 5 个类，TB371FC Android 14 API 34 上 12 项均通过，均无跳过。临时探针从构建目录注入测试源集。结束后核对包列表仅保留正式版。未测 API 26、36 和大规模语料，索引容量与性能在阶段 2 验收。
