# E19 T0 字段矩阵与差距清单

> 2026-11-22。方法：通读 `CharacterCard.kt`、`Worldbook.kt`、`RoleRepository.importCharacterCard`、`RequestContext.resolve`、`ChatCoordinator`、`CompanionViewModel.readTemplate`；规范对照 [character-card-spec-v3](https://github.com/kwaroran/character-card-spec-v3) 的 `SPEC_V3.md`（MIT，当日拉取）。结论来自静态阅读，未跑构建；ST 运行时行为细节留到 T1–T2 用例阶段以实测为准。

## 一、卡字段矩阵（V2／V3 → 星语现状）

| 字段 | V2 | V3 | 星语现状 | 判定 |
| --- | --- | --- | --- | --- |
| spec／spec_version | ✓ | chara_card_v3 | 只认 `chara_card_v2` 或「data 节点存在」；V3 卡被当 V2 读，新增字段全部忽略 | 部分 |
| name | ✓ | ✓ | 读，≤40 字 | 已支持 |
| description／personality／scenario／mes_example／system_prompt | ✓ | ✓ | 全部**拍平**成一段 `RoleEntity.prompt`（【角色描述】【性格】【场景】【系统提示】【对话示例】） | 部分（有损） |
| first_mes | ✓ | ✓ | `RoleEntity.openingMessage` | 已支持 |
| post_history_instructions | ✓ | ✓ | 在字段白名单里但从未读取 | 缺失 |
| alternate_greetings | ✓ | ✓ | 只记数量，内容不保存 | 缺失（仅计数） |
| character_book | ✓ | ✓ | entries → lore → WorldbookEntry | 部分 |
| creator／creator_notes／tags／character_version／avatar／create_date | ✓ | ✓ | 不读不存 | 缺失 |
| V3 新增：nickname／creator_notes_multilingual／source／assets／group_only_greetings／creation_date／modification_date | — | ✓ | 不读 | 缺失 |
| PNG／APNG 嵌入（`tEXt` 的 `chara`／`ccv3`） | ✓ | ✓ | 完全不支持，`readTemplate` 只收 UTF-8 JSON 文本 | 缺失 |
| CHARX 容器 | — | ✓ | 不支持 | 缺失 |

## 二、character_book.entries 矩阵

| 字段 | 星语现状 |
| --- | --- |
| keys → keywords | 已支持（≤20 个×80 字，`\n` 存储，`contains` 忽略大小写匹配） |
| content | 已支持（≤4000 字） |
| enabled | 已支持；导入默认 false |
| insertion_order → priority | **语义不同**：ST 是升序插入序，星语是 0–100 的降序优先级 |
| name／comment → title | 已支持（≤80 字，超长取 content 前 20 字） |
| secondary_keys／selective／use_regex／case_sensitive／constant | 缺失 |
| extensions（position／probability／depth／…） | 缺失 |
| V3 decorators（`@@position`／`@@depth`／…） | 缺失 |
| book 级 scan_depth／token_budget／recursive_scanning | 缺失（现状：扫当前文本 + 最近 4 条完整用户消息；预算 4000 **字符**而非 token；无递归） |

## 三、缺失模块（本轮复刻主战场）

1. **宏替换引擎**：全代码库无 `{{user}}`／`{{char}}` 处理；导入卡里的宏会原文发给模型。
2. **预设系统**：无条目化 prompt 组装；system 段由固定规则拼装（角色 prompt + 用户人设 + 关系 + 记忆 + 世界书 + 环境 + 日程 + 家园，顺序写死）。
3. **正则脚本管线**：无。
4. **卡导出**：只有自有 `RoleTemplateCodec`，不写 V2/V3 卡。
5. **插入位置控制**：世界书内容只有「system 一段」一个落点，无 before/after char、at depth、EM。

## 四、固定测试素材（fixtures/）

三份**自写样例**，不含任何真实卡内容，规避确认点 3 的隐私问题：

- `sample-card-v2.json`：V2 全字段样例（含 extensions 与 alternate_greetings）
- `sample-card-v3.json`：V3 新增字段样例（nickname／assets／group_only_greetings 等）
- `sample-chat.jsonl`：ST 聊天记录 jsonl 格式样例

真实卡素材待确认点 3 拍板后由用户提供，不入库原文。
