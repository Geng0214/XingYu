# E18 雨窗家园：构建、静态核验与设备验收

记录时间：2026-10-24～10-25。设备为 MuMu（Android 15，900×1600 / 240dpi）。界面与流程测试在一次性临时 Android 用户中完成，结束后已删除；机主（用户 0）已覆盖安装 0.41.0 并打开过家园，其世界因此升到格式 4，并领养了「团子」。

## 交付构建产物（星语 0.41.0／code42）

- 交付包：`output/local-companion-0.41.0.apk`，90,258,961 字节，SHA-256 `2c9f36491c3d425a85e9f0fe8426e4b6f9482639ac6258c5ac6eac2be99bb0a5`。
- 构建产物：`build/app/outputs/apk/release/app-release.apk`，与交付包同一份。
- 应用版本：星语 0.41.0，versionCode 42，包名 `cn.localfirst.companion`，minSdk 26，ARM64。
- Godot 场景包：`assets/home.pck`，SHA-256 `b40b28ea40f32266d9338d9ef2073efdd7b04679f80599e9de0ceccb352ac265`（院子沿用，未重编）。
- 设备验收阶段还产出过两个同代码构建：`386cec06…`（0.40.0／code41，含全部界面改动）与更早的 `8a9be846…`（布局矩阵截图取自这一版）。交付版与它们的差异只有版本号和 MCP 超时修复。

## 已执行

1. `ci/build.ps1 -EvidenceStage E18_RAIN_HOME`
   - `:app:testDebugUnitTest`：610 项，失败/错误/跳过均为 0；85 个测试类。
   - 新增 `HomePetTest` 10 项：领养、衰减边界、7 天封顶、时间回拨不衰减、交接与到点结算、角色离开清理、格式 3 读取、宠物动作编解码、角色 ID 重映射、共享世界回放；`ChatBubblesTest` 新增 1 项，核对家园摘要只在显式传入时进入系统上下文。
   - `:app:assembleRelease`：成功。
   - 过程中 `McpSessionTest > redirectNeverReachesCredentialDestination` 在一次构建里因 750ms 等待超时失败，与家园改动无关，重跑后 610 项全绿。
2. `python ci/script/verify_apk.py --stage E18_RAIN_HOME`
   - `status: PASS`，报告见 [apk-audit.json](apk-audit.json)，其中 `sha256` 与上面的最终包一致。
   - 该脚本只做静态包与合并清单检查，不含安装、Keystore 行为与明文存储扫描。
3. 设备功能流程（最终包 `386cec06…`，临时用户，全新资料）
   - 打开家园 → 领养卡（默认名"团子"，可选"小满/雨点"）→ "和初见一起领养"成功，场景出现猫与角色，气泡改为"它今天一直趴在窗边等你。"。
   - 喂食：饱食"刚吃过"→"很满足"，"一起照顾 1 次"，"今天：你 1 次 · 同伴 0 次"，"刚刚：你照顾了团子：喂食。"，手账 2 条。
   - 交接：按钮变"已交给初见"（禁用）并提示"初见 大约 2 分钟内会照看它。"，"刚刚：把团子交给初见照看。"，手账 3 条。
   - 到点自动结算：不碰屏幕等待约 2 分钟后，"一起照顾 2 次"、"今天：你 1 次 · 同伴 1 次"、"刚刚：初见照顾了团子：玩耍。"、手账 4 条，按钮恢复"让初见照看它"。
   - 重启保留：`am force-stop` 后重新进入，宠物、四项需求、默契、当日统计与手账条数全部保留（见 [03-persist-after-restart-final.png](03-persist-after-restart-final.png)）。
   - 手账：领养记忆卡 + 按时间倒序的三条记录，角色名已还原（见 [09-journal-role-names.png](09-journal-role-names.png)）。
4. 旧数据升级（同一临时用户序列）
   - 先安装 E17 交付包，家园为像素农场（home 格式 3）；覆盖安装 E18 后直接进入雨窗，旧世界的入住角色与共处天数被读取，领养卡可用（见 [10-before-upgrade-e17.png](10-before-upgrade-e17.png)、[11-after-upgrade-format4.png](11-after-upgrade-format4.png)）。
   - 点"院子"仍能进入原 Godot 农场，背包/布置/移动可用，"返回雨窗"在菜单里（见 [12-godot-yard-still-works.png](12-godot-yard-still-works.png)）。
5. 布局矩阵（截图来自上一版构建 `8a9be846c2334fabd8abffc1744bef751720f16c509bdd94719ab2e10d52ec40`；最终版只改了照顾面板"刚刚："一行的角色名还原，未动布局代码，且最终版在同一台模拟器上复验了竖屏 100% 字号的完整流程）
   - 竖屏 100% 字号：照顾面板一屏放下需求、四个动作、交接与手账入口（[02-care-sheet-final.png](02-care-sheet-final.png)）。
   - 竖屏 200% 字号：需求标签"饱食/心情/精力/清洁"完整，动作为 2×2，交接按钮可见（[04-font200-portrait.png](04-font200-portrait.png)）。
   - 横屏 100% 字号：场景铺满无黑边，顶部 HUD 与四个动作直接可见（[05-landscape-normal-font.png](05-landscape-normal-font.png)）。
   - 横屏 200% 字号：面板占满可视高度，需向上滑一次才看到动作区；滑到后四个动作、交接按钮、默契与"一起照顾 N 次"完整无截断（[06-landscape-font200.png](06-landscape-font200.png)、[07-landscape-font200-scrolled.png](07-landscape-font200-scrolled.png)）。

## 设备上发现并已修掉的问题

- 200% 字号下需求标签被压成一个字、手账时间列截断 → 标签列与时间列按 fontScale 自适应。
- 横屏场景画到应用栏和引导条上、两侧留黑边 → 场景 `clipToBounds()`，去掉缩放上限。
- 横屏面板盖住顶部 HUD、宽屏动作区被挤到折叠线以下 → 宽屏面板高度改为可视高度减 HUD，并把动作/交接排在默契与当日统计之前。
- 照顾面板"刚刚："一行直接透出账本原文，出现"TA"占位（"把团子交给 TA 照看。"）→ 统一走手账的角色名还原，设备上复验为"初见照顾了团子：玩耍。"。

## 部署（0.40.0 → 0.41.0 覆盖安装）

1. 交付版构建：`ci/build.ps1 -EvidenceStage E18_RAIN_HOME` → 610 项 JVM（85 个测试类，失败／错误／跳过均为 0）+ `:app:assembleRelease` 成功；`verify_apk.py --stage E18_RAIN_HOME` 对 0.41.0／code42 判定 `PASS`，见 [apk-audit.json](apk-audit.json)。
2. 构建过程中 `McpSessionTest > redirectNeverReachesCredentialDestination` 再次偶发失败，查明是真缺陷而非抖动：`RemoteMcpSession.guarded` 的协程 `withTimeout(timeoutMs)` 与 Ktor 的 call-context 清理回调竞争，超时以 `CancellationException` 从任务完成处理器抛出，绕过错误映射冒泡到调用方。修法：传输层（OkHttp `callTimeout`、Ktor `HttpTimeout`，均按 `timeoutMs`）先超时，协程超时保护改为 `timeoutMs + 500ms`；并补认引擎超时经 MCP SDK 包装后只剩 `InterruptedIOException` 的形态，否则会被误判成 `PROTOCOL`。修复后 MCP 11 项与全量 610 项均通过。
3. 用仓库入口 `ci/install.ps1 -Serial 127.0.0.1:16384 -SdkRoot <sdk>` 覆盖安装到 MuMu 机主用户（内部为 `adb install -r`，未卸载、未清空数据）：`dumpsys package` 显示 versionName 0.41.0／versionCode 42；冷启动后原「你好」角色与最近一条消息、日期保留（[13-deployed-0.41.0-owner-chat.png](13-deployed-0.41.0-owner-chat.png)）；脚本确认设备上只有一个 `cn.localfirst.companion` 包。
4. 机主存档的家园首次打开已执行：旧世界（格式 3）读出"共处第 23 天"与居民「你好」，雨窗与领养卡正常挂载（[14-owner-format3-first-open.png](14-owner-format3-first-open.png)）；点"院子"进入原 Godot 农场，160 家园币、六块菜地、池塘与居民进度全部保留，日志无 FATAL、SQLite 或迁移异常（[15-owner-yard-real-progress.png](15-owner-yard-real-progress.png)）。这份存档从此是格式 4，0.40.0 已无法再打开它。
5. 机主实例上发现并修掉一个语义缺陷：顶部"共处第 N 天"在领养后改用了宠物的到家天数，23 天会突然变回 1 天。改为始终按世界 `createdAt` 计数，宠物的天数只留在照顾面板（"幼猫，到家第 1 天"）和手账（"到家第 1 天，窗边一直亮着灯。"）里。修复后的构建重新覆盖安装，机主数据复验：HUD 回到"共处第 23 天"、宠物"团子"仍在、四项需求与交接按钮（"让你好照看它"）正常（[16-owner-fixed-day-count.png](16-owner-fixed-day-count.png)、[17-owner-journal-pet-days.png](17-owner-journal-pet-days.png)）。
6. 交付包因此重出过一次同名版本：0.41.0／code42 从未对外分发，所以没有另起版本号。当前交付哈希 `2c9f36491c3d425a85e9f0fe8426e4b6f9482639ac6258c5ac6eac2be99bb0a5`；上一版 `4afefb98…` 与它只差这一处天数标注。

## 数据边界

- 宠物写入共享家园 JSON，家园格式 3→4；格式 3 继续可读，下一次写入升级为 4。
- 没有新增数据库表，schema 35 和备份 v33 不变；没有第二份宠物存档。
- 角色照顾、需求衰减和交接全部是本地规则；聊天只注入一句只读摘要，且仅对已入住、非 raw 角色。
- 宠物不自动消耗材料、不自动领奖、不做死亡。

## 尚未验收

- 机主存档已实测格式 3→4 与院子进度保留，但没有做“升级后回滚到 0.40.0”的验证（设计上就不支持，旧版读不了格式 4）。
- 横屏 200% 字号需要一次滚动才看到动作区，属于可接受但未再优化的体验点。
- 未做 TalkBack/无障碍朗读、真实手机（仅模拟器）、性能与电量、暗色/日间主题切换（雨窗本身固定暮色）。
- 未做在线模型请求：聊天回流摘要只由 JVM 规则测试覆盖，没有观察真实模型如何引用这句话。
- 未做个人备份导出/恢复对格式 4 宠物的往返验证（备份格式未变，但缺少一次真机往返记录）。
- 长时离线衰减（>7 天封顶）只有 JVM 规则测试，没有设备改时钟复验。
