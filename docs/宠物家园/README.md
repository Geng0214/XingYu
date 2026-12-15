# 宠物家园

从底栏打开「家园」，选一只小猫并命名，点「带回家」。领养时可选择一个聊天角色一起养，也可自己养。每台设备共用一只猫和一座小院。

小猫上方显示合养人头像、猫名和饱食、清洁、精力三条进度。点头像或「选合养人」可以更改合养人。合养人使用已有聊天头像，换聊天不会改变这项选择。删除该角色会解除合养，猫和小院都保留。

右侧竖排选择房间，下面的按钮会随房间改变。也能直接点食盆、浴缸或小床。

| 房间 | 点一下 | 对应状态 |
| --- | --- | --- |
| [餐厅](../../app/src/main/res/drawable-nodpi/pet_dining.webp) | 食盆或「喂食」 | 饱食 |
| [卫生间](../../app/src/main/res/drawable-nodpi/pet_bath.webp) | 浴缸或「洗澡」 | 清洁 |
| [卧室](../../app/src/main/res/drawable-nodpi/pet_bedroom.webp) | 小床或「休息」 | 精力 |

![金黄格纹窗帘下的餐厅和猫碗](../../app/src/main/res/drawable-nodpi/pet_dining.webp)

![薄荷绿瓷砖和低矮浴缸](../../app/src/main/res/drawable-nodpi/pet_bath.webp)

![蓝紫色夜空和星星软床](../../app/src/main/res/drawable-nodpi/pet_bedroom.webp)

以上为三张空房间底图。应用单独绘制小猫，并按房间切换动作。横屏和竖屏的入口位置一致。

![领养时可选的三只小猫](../../app/src/main/res/drawable-nodpi/pet_kittens.webp)

## 进小院

点房间下方的「小院」进入像素地图，未领养时也可以从选猫页进入。点草地让猫走过去。点地图上方的小屋或「回屋」回到刚才的房间。系统返回键先关闭当前活动，再回屋。

| 去哪里 | 怎么玩 |
| --- | --- |
| 左侧六块田 | 选空地播种。胡萝卜、番茄、棉花分别需要 5、10、15 分钟。每种有两粒种子，浇水能提前 1 分钟，浇水后花 10 金币施肥可立即成熟。每次收获 3 份，收获或清理后归还种子。 |
| 右侧池塘 | 点「抛竿」，等浮漂下沉并出现提示，在 2.5 秒内收竿。成功后得到一条鲜鱼，60 秒后可再钓。 |
| 树木、石头、浆果丛 | 每次得到 2 份，采集点各自需要 2 分钟再生。 |
| 篝火、工作台 | 一条鲜鱼加一份木材制成烤鱼。也能制作汤、沙拉、浆果酱和棉布。 |
| 背包 | 点「给小猫喂一条烤鱼」消耗一份烤鱼并恢复饱食。多余物品可以出售换金币。 |

横屏在地图右侧操作，竖屏在地图下方操作。活动按钮与地图使用同一份进度，离开家园后作物按实际经过的时间生长。房间与小院都由本机处理，无需模型服务。

## 存档

- 领养后各项初始值为 70%。照顾后对应项恢复到 100%。饱食、清洁和精力从满值降到 0 分别需要 12、36 和 18 小时。降到 0 仍可正常照顾。
- 从 Room 44 更新到 45 时，保留现有猫和最近照顾时间，合养人由用户选择。第一次进小院会创建新记录，初始有 30 金币。
- 从 Room 43 或更早的数据库升级仍会在 43 → 44 时删除旧家园与事件表。旧猫、居民、手账、合养记录、田地和物资会清除。聊天和角色保留。
- 加密备份 v41 保存宠物、合养人关联和小院进度。恢复时分别保留本机已有的猫和小院。导入的合养关系指向同时导入的角色。v40 只含宠物资料和最近照顾时间，v39 及更早的旧家园内容会被跳过。已有导出文件保持原样。

## 代码与素材

[房间与领养](../../app/src/main/java/com/ai/assistance/operit/ui/main/HomePages.kt) · [实时小猫](../../app/src/main/java/com/ai/assistance/operit/ui/main/RoomKitten.kt) · [状态规则](../../app/src/main/java/com/ai/assistance/operit/data/model/RoomPet.kt) · [读写和迁移](../../app/src/main/java/com/ai/assistance/operit/data/db/PetSpaceDao.kt) · [插画提示词](生成提示词.md)

[小院入口](../../app/src/main/java/com/ai/assistance/operit/ui/main/YardPage.kt) · [地图绘制](../../app/src/main/java/com/ai/assistance/operit/ui/main/YardScenery.kt) · [操作面板](../../app/src/main/java/com/ai/assistance/operit/ui/main/YardActivities.kt) · [地形和路径](../../app/src/main/java/com/ai/assistance/operit/data/model/YardMap.kt) · [物品和生长规则](../../app/src/main/java/com/ai/assistance/operit/data/model/PetYard.kt)

小院采用原项目的 30 × 27 格布局，由 Compose 绘制。[城镇图集](../../app/src/main/res/drawable-nodpi/yard_town.png)和[农场图集](../../app/src/main/res/drawable-nodpi/yard_farm.png)来自 Kenney 的 [Tiny Town](https://kenney.nl/assets/tiny-town) 和 [Tiny Farm](https://kenney.nl/assets/tiny-farm)，许可均为 CC0。物品图标沿用原项目的像素绘制代码。

本页展示的是原画素材。小院正式包已在小新平板[覆盖安装](../../evidence/PET_YARD/installation.md)，联想安全中心再次告警，尚未验证新版界面与存档迁移。
