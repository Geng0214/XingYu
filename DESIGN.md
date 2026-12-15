---
name: 星语
description: 星语的宠物家园、日程与聊天界面
colors:
  pet-linen: "#FFF7E7"
  pet-walnut: "#50382C"
  pet-dining: "#93461D"
  pet-bath: "#1E6864"
  pet-bedroom: "#514979"
  pet-yard: "#336047"
rounded:
  pet-room-tab: "20dp"
  pet-adoption: "28dp"
spacing:
  pet-overlay-inset: "12dp"
  planner-inline-tight: "4dp"
  planner-field-stack-gap: "10dp"
  planner-row-gap: "12dp"
  planner-phone-inset: "16dp"
  planner-wide-inset: "24dp"
  planner-column-gap: "32dp"
  planner-bottom-clearance: "88dp"
components:
  pet-room-tab:
    rounded: "{rounded.pet-room-tab}"
    height: "52dp"
  pet-adoption:
    rounded: "{rounded.pet-adoption}"
  planner-header:
    padding: "8dp"
  planner-calendar-day:
    height: "56dp"
    padding: "6dp 0dp"
  planner-time-gutter:
    width: "64dp"
  planner-month-pane-wide:
    width: "360dp"
  planner-timeline-row:
    padding: "8dp 4dp 12dp 12dp"
  planner-date-field:
    height: "64dp"
    padding: "12dp"
  planner-time-field:
    height: "64dp"
    padding: "12dp"
  planner-add-action:
    padding: "{spacing.planner-phone-inset}"
---

# Design System: 星语

## Overview

家园是[一只小猫的海边小屋](docs/宠物家园/README.md)。三张手绘插画共用正面视角，房间由窗景、家具和光线区分。小猫上方是合养人头像、猫名和三项进度，房间键始终在右侧。下方深绿色「小院」通向像素田园。

## Colors

餐厅用栗棕色配金色格纹，卫生间用深青色配薄荷绿瓷砖，卧室用靛紫色配星空与夜灯。亚麻白底和胡桃木色文字在三间房保持一致。插画不含按钮和文字。

日程选中日期使用 `primary/onPrimary`，未选中的今天用 `primary` 细描边；邻月日期、说明及分享状态使用 `onSurfaceVariant`。普通日期与分类栏使用 `surface`，记录行使用 `surfaceContainerLow`，空态图标容器使用 `surfaceContainerHigh`，分隔线使用 `outlineVariant`，逾期组标题、输入错误和删除菜单使用 `error`。这些都是当前 `ColorScheme` 的运行时绑定，未增加固定灰绿十六进制色或合成色阶；日间／夜间及用户自定义主题继续生效。

## Typography

猫名和小院入口使用 `titleMedium`，房间与照顾按钮用 `labelLarge`，进度百分比用 `labelSmall`。领养姓名单行输入，最多 12 个字符。

日程页面与当天标题使用 `titleLarge`，月份、日期数字、记录标题及选择器标题使用 `titleMedium`，分组标题使用 `titleSmall`；备注与说明使用 `bodyMedium`，日期／时间字段值使用 `bodyLarge`，角色名、时区与状态使用 `bodySmall`。时间列使用 `labelLarge`、结束时间与星期使用 `labelMedium`，年度标记使用 `labelSmall`。日程没有独立固定 sp 尺度；标题加粗与完成删除线在同一 Material 类型角色上表达状态，记录备注最多两行并省略。

**The Planner Type Rule.** 日程文字继续使用当前 Material 类型角色；大字号将时间移入记录内容，并让表单与选择器正文滚动，操作按钮保留独立区域。

## Layout

[家园页](app/src/main/java/com/ai/assistance/operit/ui/main/HomePages.kt)以正方形底图的中心线定位小猫和家具点击区。宽度小于 460dp 或高度小于 380dp 时右栏宽 76dp，其余宽 88dp。状态牌对齐猫耳，窄屏向左让出右栏。家具和对应按钮共用一次操作，朗读只公布按钮。

[实时小猫](app/src/main/java/com/ai/assistance/operit/ui/main/RoomKitten.kt)用领养图集的耳朵、背毛和面颊纹理绘制。照顾后由数据库更新触发 3.9 秒动作。水面遮住猫爪，猫床托住脚底。

### 日程（E16）

日程保留紧凑角色标题、可横向滚动的四分类栏和单一添加 FAB。前言 `planner-*` 只记录当前源码中的局部尺寸；`planner-calendar-day.height` 与日期／时间字段的 `height` 是最小高度，月历栏宽只用于宽屏，记录行 `padding` 按上、右、下、左排列。

| 条件 | 当前布局 |
| --- | --- |
| 内容宽至少 840dp、有效字号低于 1.5，且为日历视图的日程／待办／纪念日 | 完整月历与当天安排并排；两栏独立滚动，总内容最大 1100dp，月历栏使用 `planner-month-pane-wide`；边距、栏间距与底部空间来自对应前言 token。 |
| 其他尺寸或大字号 | 单列可滚动，使用 `planner-phone-inset` 与 `planner-bottom-clearance`；周历可展开月历。全部记录与经期视图不显示日历。 |
| 有效字号至少 1.5 | 移除独立时间列，时间在记录标题前显示；时间输入的小时与分钟竖排。 |
| 编辑器字段可用宽小于 360dp，或有效字号至少 1.2 | 日期与时间入口竖排；普通横排时间入口宽 132dp。 |
| 编辑器与选择器正文 | 使用 `adaptiveDialogContentMaxHeight` 并滚动；为标题／操作预留 `96dp + 96dp × max(fontScale, 1)`，正文高度不超过窗口剩余空间。 |

周与月网格从周一开始，七列等宽；日期图格使用前言最小高度。在本轮 375dp 手机矩阵中图格宽约 49dp，图标操作采用 Material `IconButton` 的 48dp 触控目标。日期语义包含完整年月日、星期、今天、真实安排数及选中状态；小点最多三个，不能代替完整数量语义。上述尺寸观察只覆盖已提供矩阵。

**The Planner Calendar Rule.** 日历是既有记录按设备时区生成的投影；日期标记与当天时间线读取同一真实记录，全部入口保留其他日期的可发现性。

## Elevation & Depth

状态牌使用 2dp 阴影，照顾按钮使用 4dp 阴影。场景光影来自插画。

日程记录行是默认零阴影的 `Surface`，使用主题容器色形成层次；FAB 和对话框沿用 Material 默认深度。周／月切换使用 Compose `animateContentSize()` 默认规格，未另定义日程动画时长、缓动或全应用运动 token；日程系统移除动画的设备体验本轮未验收。

## Shapes

房间选项、状态牌和领养面板分别使用 20dp、22dp 和 28dp 圆角。

日程日期图格绑定 `MaterialTheme.shapes.medium`，记录行绑定 `large`，日期／时间入口绑定 `small`；小点与空态容器采用 `CircleShape`。实际圆角跟随应用的默认／紧凑／柔和设置，因此前言不把截图圆角写成固定日程尺度。

## Components

家园以食盆、浴缸和软床对应三项操作。小院地图保持 30 × 27 的比例，横屏宽度达到 560dp 时，活动面板与地图左右并排，其他尺寸按上下排列。日程沿用原生组件。

### 日程原生组件与 E16 验证范围

- **日期与当天安排：** `PlannerCalendarPane` 在手机显示可展开周历，宽屏显示完整月历；`PlannerAgenda` 在日历与全部记录间切换。时间线读取设备时区的真实本地午夜边界，跨天显示“跨天／次日”；年度纪念日沿用记录原时区和非闰年 2 月 29 日按 2 月 28 日展示的规则。
- **记录行与待办：** 轻容器色、时间列、标题、备注和分享／提醒状态共同形成层级。完成使用原生 `Checkbox`、标题删除线和已完成分组；全部待办按已逾期、今天、之后、已完成分组。逐条编辑／删除位于 `DropdownMenu`，删除另有确认。
- **日期／时间编辑：** 日期是 Compose `DatePickerDialog/DatePicker`，年范围 1900～9999，选值毫秒按 UTC 日历日期解释，关闭自由文本模式切换。时间是 Material `AlertDialog` 内两个数字 `OutlinedTextField`，明确 24 小时制，小时 0～23、分钟 0～59，字段最多两位，合法时启用确定；没有使用平台时钟盘。编辑器保留结束时间、提醒 `FilterChip`、逐条分享 `Switch` 与保存／取消。
- **说明与空态：** “分享与提醒”入口展示可展开分享预览、设备时区及本机提醒限制。新记录默认不分享；经期只展示输入的记录和敏感分享说明，不预测周期。空态说明当前没有安排，提供实际添加操作，不写入演示记录。
- **主题图标：** 全部经由 [ThemedIcons](app/src/main/java/com/ai/assistance/operit/ui/main/ThemedIcons.kt) 绑定实心、线框和柔彩偏好；新增家族和镜像箭头分别登记，保留严格 `getValue` 查找。

**The Planner Flat Row Rule.** 日程记录依靠时间、标题与轻容器色分层；分享／提醒图标表达真实状态，完成状态同时给出复选框与文字样式。

下列仅复述已提供 E16 原生证据，本 documenter 没有运行构建、测试、扫描或设备操作；只核对源码、记录，并打开当天安排、200% 编辑器和夜间平板三张代表截图。

| 已提供证据 | 结论边界 |
| --- | --- |
| [E16 完整复核](evidence/E16_PLANNER_UI/finish-review.md) | 独立 reviewer 逐张查看 13 张必需最终截图及 2 张基线，disposition 为 `ship`，必需修复为空；只覆盖本轮日程与 MuMu 矩阵。code-led 局部扩展，没有 approved comp、decision comp、QUALITY BAR 卡或 HTML／CSS detector。 |
| [原生验收与截图](evidence/E16_PLANNER_UI/validation.md) | 375dp 手机 100%／200% 字号；横屏 1600 × 900、density240；平板 1920 × 1200、density160 日间／夜间；用户窗口 900 × 1600、density240／600dp。包含空态、真实临时安排、待办完成、编辑、日期与时间输入。 |
| [JVM 摘要](evidence/E16_PLANNER_UI/jvm-summary.json)与 [图标专项](evidence/E16_PLANNER_UI/icon-test.xml) | 全量 JVM 576 项（含 6 项日历）在图标登记修正前通过；修正后另有 1 项图标契约通过。最后选择器与字号修改后只重建 Release 并实际操作，未重跑全量 JVM。 |
| [APK 核验](evidence/E16_PLANNER_UI/apk-audit.json)与 [安装摘要](evidence/E16_PLANNER_UI/release-device.json) | 星语 0.39.0／code40，90,164,985 字节，SHA-256 `33d74af300927f390cbbd02f1a4b2f6ad9401d74b52abb648c99de7563cfc8fa`；v2 签名、16KB 对齐和包静态核验通过，安装包与交付包哈希一致，正式身份仅 `cn.localfirst.companion`。 |
| [记录清理与恢复](evidence/E16_PLANNER_UI/release-device.json) | 三条 UI 创建的 `E16_QA_*` 临时记录默认私密、提醒关闭，逐条删除；未保存经期。恢复物理尺寸／density，无覆盖，fontScale1、animator0.5、自动旋转1、日间主题。原角色与最近聊天可见，不是完整数据库比对。 |
| [最终运行查询](evidence/E16_PLANNER_UI/runtime-final.json) | 14:03 起被筛选的 AndroidRuntime 崩溃缓冲无新条目；不证明全部错误、ANR、性能或电量正常。 |

本轮角色空间、schema34、backup32、home format3 不变；没有复测 E15 家园。真机、TalkBack、预测返回、通知实际发送、隐私锁认证、在线模型、性能／电量及日程移除动画没有本轮验收；年度纪念日与经期编辑操作只由构建线程记录支持，没有逐态截图。E15 已记录的五份未改品牌／其他功能资产溯源元数据缺失仍是预存漂移，本轮不修复；E16 未新增 shipping raster，不把官方网页读取写成第三方截图验证。

## 聊天首页、角色动态与私聊输入区

小新平板上的爱语私聊把笑脸和加号放在输入框右侧。点加号后，一排通话、拍照、相册等图标浮在输入框上方。点笑脸会打开带分类、添加和多选的表情包面板。星语保留抱星猫横幅、角色头像与自选气泡色，在输入框下方展示带文字的快捷操作。

- 横幅使用深紫 `#20163D`、夜紫 `#402966`、星光白 `#FFF2DA` 和暖金 `#FFDEA4`。左侧保留标题与操作的对比度，右侧裁切抱星猫插画。标题使用系统和用户主题指定的字体，用加粗重量区分正文。
- 首页的横幅随列表滚动，搜索期间收起。私聊列表用带细边和头像轮廓的卡片，置顶使用主题次色；群聊沿用独立卡片。大屏居中限宽，会话名称、预览和已有菜单继续按原顺序读取。
- 默认底栏等宽排列「聊天、动态、家园、生活、我的」，家园居中，与其他入口同级。普通底栏和玻璃底栏共用固定顺序与选中状态。
- 右滑会话列表时，[应用管理](app/src/main/java/com/ai/assistance/operit/ui/main/InboxManagement.kt)从左侧跟手进入前景。聊天与底栏共同下沉，横移幅度为前景的 16%，缩放至 88%，向下移动至多 28 dp。前景右边缘的圆角和阴影在滑动中点最明显，停稳后收起。拖动折返时沿同一路径复原。开启系统「移除动画」时保留水平拖动，取消缩放、下移和明暗变化。管理页沿用抱星猫横幅，在「角色动态」按钮的位置显示当前版本。菜单单列左对齐，居中限宽 680 dp，行高至少 56 dp。分组标题与细分隔线区分服务与扩展、版本、关于与帮助。标题和图标跟随当前主题。左滑或按返回键可回到会话列表。
- 角色动态使用角色名横幅，按发布者给动态卡片不同的浅色底。点赞和评论用带选中状态的按钮，发帖与生成草稿按钮可随字号折行。
- 私聊标题居中，两边各为返回和菜单留出空间。输入栏从左到右为麦克风、圆角文本框、笑脸和圆圈加号。有草稿或附件时显示发送键，生成期间显示停止键。切换语音后麦克风变为键盘，正文区变为「按住说话」。
- 笑脸展开「表情」「表情包」两页。常用表情可连续插入，退格按完整字符处理。表情包首格导入本机图片，选择后在输入栏上方预览。加号面板使用 54 dp 圆角方形图标和文字，常规手机四列，窄窗口三列，宽平板七列。面板与软键盘分开显示，轻点聊天区收起面板。
- 表情包按导入入口、角色素材、内置小猫排列。7 张[星语小猫](app/src/main/java/com/ai/assistance/operit/ui/main/StarCatSticker.kt)使用项目内绘制的路径。缩略图保留透明背景，发送时生成 384 × 384 的白底 JPEG。
- 语音设备由用户选定。按住时连接，出现录音状态后可说话，松开预览。上滑 56 dp 后松手取消，取消状态使用错误色和明确文案。录音中禁用输入模式切换，防止手势结束前移除录音按钮。

2026-12-12 在小新 Pad Pro 12.7 竖屏核对单行输入栏、软键盘切换、表情包、加号面板与聊天设置。柔彩主题的禁用按钮通过整体透明度区分，避免图标自带底色遮盖禁用提示。语音手势、横屏和大字号待复核。详见[平板安装记录](evidence/E21_CHAT_COMPOSER/validation.md)。

## 家园验收范围

三张插画、小院与状态牌已接入源码。屏幕裁切、触控、动画、收竿提示和设备升级尚未上机验收。

## Do's and Don'ts

### Do:

- **Do** 保持宠物、家具和点击区域对齐。
- **Do** 让原生容器、输入和文字继承当前 Material 主题、字体与系统字号。
- **Do** 分别记录源码事实、模拟器观察、专项复核、来源与未验证范围。
- **Do** 让日程日期标记、时间线与全部记录入口使用同一真实记录投影。
- **Do** 让日程大字号布局、编辑正文与选择器正文滚动，保留独立确认操作。
- **Do** 让日程颜色、类型角色、形状与图标继续跟随当前应用主题。
- **Do** 让宠物照顾独立于聊天与角色。

### Don't:

- **Don't** 在房间和小院绘制人物，或恢复手账与红球入口。
- **Don't** 将日程局部尺寸推广到家园，或把可选主题截图固化为全应用色板。
- **Don't** 将 E16 的 MuMu 矩阵、空崩溃缓冲或修改前的 JVM 结果扩大为全应用／真机认证。
