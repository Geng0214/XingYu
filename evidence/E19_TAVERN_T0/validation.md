# E19 TAVERN T0：盘点与基线

记录时间：2026-11-22。纯静态盘点，无构建、无设备操作。

## 已执行

1. 通读聊天核六处源码：`CharacterCard.kt`（89 行）、`Worldbook.kt`（65 行）、`RoleRepository.importCharacterCard`、`RequestContext.resolve`、`ChatCoordinator.start/preparePayload`、`CompanionViewModel.readTemplate/importCharacterCard`。
2. 拉取 [character-card-spec-v3](https://github.com/kwaroran/character-card-spec-v3)（MIT）的 `SPEC_V3.md` 字段定义，与 V2 事实格式逐字段对照。
3. 产出[字段矩阵与差距清单](field-matrix.md)与三件自写测试素材（[fixtures/](sample-card-v2.json)）。

## 结论

- 卡解析需在 T1 重做：V3 识别、字段拆分保存（替代拍平）、PNG `tEXt` 嵌入、`post_history_instructions` 与 `alternate_greetings` 落库。
- 世界书选择器需在 T2 重写：位置、递归、概率、分组、token 预算、插入序语义对齐。
- T3（正则与宏）、T4（预设）为全新模块，代码库无对应实现。
- 现有可复用底座：群聊、provider 流式、SQLCipher、`RequestContext` 的 system 拼装管线与 85 个 JVM 测试类基建。

## 未执行

- 构建、单元测试、设备验收：T0 为纯文档阶段，按 AGENTS.md 默认不跑构建。
- 真实卡素材：待确认点 3 拍板后提供，本阶段用自写样例代替。

## 待拍板（T1 开工前）

1. 版本号策略：0.42.0 起步还是复刻期继续 0.41.x。
2. 兼容边界文档位置：docs 单独一页还是并入使用与升级。
3. 真实卡测试素材的脱敏与入库方式。
