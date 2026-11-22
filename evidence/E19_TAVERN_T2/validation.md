# E19 TAVERN T2：世界书规则构建与静态核验

记录时间：2026-11-22。T2（世界书规则）阶段验收：全量 JVM 检查与 Release 构建，无设备操作。

## 构建产物

- 路径：`build/app/outputs/apk/release/app-release.apk`（构建产物，非交付包）。
- 大小：90,275,345 字节；SHA-256 `09e927d590c6d0bcfac45c10a72b55af54bede03a4ea5c3de74630932006b112`。
- 应用版本：星语 0.42.0，versionCode 43。

## 实现

- `worldbook_entries` 新增 `extensions` 列（schema 36→37，`WorldbookRulesMigration` 仅一列、默认 `{}`）；备份载荷 v34→v35，v31～v34 旧档经 `realign`（按名复制，extensions 缺席补 `{}`，其余列缺失即报错）升到当前布局。
- 条目规则解析（`WorldbookRules`）：位置 0–6、深度 0–32、角色 system/user/assistant、次级键与四种 selective 逻辑（AND ANY／NOT ALL／NOT ANY／AND ALL）、概率与 useProbability、prevent_recursion／exclude_recursion、use_regex；卡导入时 V2 extensions 与 V3 条目级字段统一并入（条目级优先），超限拒绝。
- 选择器重写：插入序改为升序（对齐 ST 的 insertion_order）；预算从 4000 字符改为 2048 token（确定性估算器：CJK 按 1、ASCII 每 4 字符 1）；递归循环上限 10，`exclude_recursion` 语义为「只能被初始扫描激活」；`prevent_recursion` 阻断自身内容继续喂扫描。
- 注入位置：before/after 角色提示、atDepth（按「深度+角色」合并成一条，从末尾数第 N 条插入）；位置 2/3（作者注释）与 5/6（示例消息）无独立落点，按 after 处理，差异记入兼容边界文档。
- 请求组装：`RequestContext` 接收 beforeInstruction／afterInstruction／depthTurns 三段；世界书预览 UI 改为 token 口径并新增「概率未命中」「递归排除」两种原因文案。

## 已执行

- 全量 JVM：**623 项（86 个测试类，失败、错误、跳过均为 0）**，其中 WorldbookTest 新增 5 项（递归链与两守卫、位置拆分与 atDepth 轮次、selective 四逻辑与概率门、正则键与规则校验、token 估算器）。
- Release 构建成功；`verify_apk.py --stage E19_TAVERN_T2` 对 43／0.42.0 判定 `PASS`，见 [apk-audit.json](apk-audit.json)。

## 过程中发现并修复

- 两处 `List<...>=` 泛型尖括号紧贴 `=` 被词法器合成 `>=` 的解析陷阱（Worldbook.kt 构造参数、realign 返回类型）。
- 首版选择器遗漏 `trigger=="always"` 直通分支；`exclude_recursion` 初版按 pass 轮次判定，同一轮内被前序条目内容激活的条目漏判——改为「初始扫描命中」语义。
- 旧档升级链（v31～v34 与 currentRows）对新增列缺默认——新增 `realign` 显式契约后全部兼容。
- `BackupTest` 五处格式常量断言随 v35/37 更新；未来版本探测改 36；schema 对照表补 36→tablesV34、37→tables 配对。

## 尚未验收

- 设备流程：导入带 position/递归/概率的真实酒馆卡在 MuMu 上的实际注入效果未验（本轮无设备操作）。
- 世界书条目规则的界面编辑入口未做（当前规则由卡导入携带，边界文档已注明）。
