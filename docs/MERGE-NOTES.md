# 合并决策记录（CarLife 框架 + 启动盒子卡片）

记录"为什么这样做"，避免下次有人重新发明一遍或踩同一个坑。

## 1. 为什么以 apktool 工程（而不是重写一个 launcher）为主框架

CarLife 本体是别人编译好的 APK，没有源码。它的连接状态机、投屏管线、设置页都在 smali 里，
重写等于放弃这些能力。所以项目骨架必须是"apktool 基线 + 脚本化改造"，新增功能以 Java 写好、
编成 dex、反成 smali 后并进去。

这也决定了两个硬约束：

- **单 dex、无 androidx、无第三方依赖**：合并 dex 到 `classes.dex` 时不能引入新库；
- **`proj/` 永远是可丢弃的产物**：每次构建从 `base/` 重新生成，任何人手改 `proj/` 都会丢失。

## 2. 为什么新类放在 `com.mukele.carlife.box` 包

默认包（`LDesktopSetup;` 那种）能编译、能注入，但 **manifest 里注册不了**：
`android:name="BoxManageActivity"` 会被解析成 `<包名>.BoxManageActivity`，而默认包的类不带包前缀，
Activity 起不来（`ClassNotFoundException`）。管理页需要 manifest 注册，所以整个模块统一带包。

代价是注入语句要写全限定名：
`invoke-static/range {p0 .. p0}, Lcom/mukele/carlife/box/BoxDesktop;->attach(Landroid/app/Activity;)V`。

## 3. 注入点为什么是 `onCreate` 末尾的 `return-void` 之前

- `onCreate` 第一行是 `invoke-super … onCreate`，前面还有 USB 拉起门（旧工程加的），末尾才是 setContentView 之后。
- 但即便在 `onCreate` 里调，`findViewById` 也不一定能拿到子布局里的控件（include 的 inflate 顺序问题），
  所以 `BoxDesktop.attach()` 内部把真正的渲染 `post` 到 decorView 队列，等首次 layout 之后再做。
- `.locals 26` ⇒ `p0` 落在 `v26`，`invoke-static` 的 35c 编码只接受 v0–v15，
  必须写 `invoke-static/range {p0 .. p0}`，否则 smali 直接报 `Invalid register: v26`。

## 4. 为什么用 `getIdentifier` 而不是 R 类

基线 smali 里所有资源 id 都是**数值常量**（没有 `Lcom/baidu/carlifevehicle/R$id;` 引用），
apktool 打包时按 `public.xml` 固定已有 id、给新增 `@+id` 分配空闲 id。
Java 侧如果引用 `R.id.desktopAppGrid`，编译期需要真实 R 类，而我们的 Java 是脱离工程单独编的；
用 `getIdentifier("desktopAppGrid","id", getPackageName())` 两边解耦，id 换号也不影响。

代价：**名字打错不会编译报错，只会静默返回 0**。所以 `verify.py` 专门断言这 7 个 id 名
真的进了 `resources.arsc`，这是本工程最容易犯且最难发现的错。

## 5. 为什么卡片是"网格 + 显式排序"而不是"一排 + 拖拽"

- 车机典型 1280×720、density 2.0 ⇒ 640dp 宽；连接卡（含 260dp 进度条与 padding）就吃掉约 330dp，
  一排只能放两张卡，再多就被裁掉（旧 mod2 那版就是这样）。
  改成最多两行、列数按 `widthPx/density` 算（2~4 列），窄屏 2×2、宽屏 4×2，一页最多 7 卡 + 「+」。
- 拖拽排序在车机上误触率极高（手指粗、车在动），且实现需要 `ItemTouchHelper`（androidx，禁用）。
  改成显式「左移 / 右移」+ 管理页「↑ ↓」，一次一格，反馈确定。

## 6. 互斥启动：为什么卡片集合本身就是互斥集合

启动盒子原来的做法是每张卡手填 `stopPkgs`。在 CarLife 里这套卡片天然就是"投屏应用集合"
（CarLife / CarPlay / HiCar 会互抢 USB 与音频通道），再让用户手填包名既冗余又容易填错。
所以改成"启动一张卡 → 停掉其它所有已加卡片的包"，逻辑在 `BoxLaunch.stopOthers`。

`am force-stop` 其他包在非 root 上车机通常被拒，代码把拒绝识别为 `Security exception/permission/denied`，
转成一句可见提示，不吞掉、也不假装成功。

## 7. 刷新时机：为什么是 1 秒指纹比对

管理页是独立 Activity，返回待机页时我们拿不到回调（不能覆写 `CarlifeActivity`），
`onResume` 也不会通知到静态类。可选方案：

| 方案 | 问题 |
|---|---|
| 自定义 Application + ActivityLifecycleCallbacks | 要改 manifest 的 `android:name`，与 CarLife 自己的 Application 冲突 |
| 广播 | 多一个组件与权限面，收益不值 |
| 轮询渲染 | 每帧重建卡片，2G 车机直接卡 |
| **1 秒读一次 prefs 指纹，变了才重画** | 成本是一次字符串比较，数据变了才重建 —— 选这个 |

窗口 token 为空时（Activity 已销毁）自动停表，不留后台轮询。

## 8. 旧卡片的迁移

旧 mod2~mod7 把包名直接存在 `carlife_settings` 的 `desktop_cards`（JSON 字符串数组）里。
`BoxStore.load` 在 `box_cards` 为空时读旧键，包名 → 补上 LAUNCHER 入口 Activity → 写新格式 → 删旧键。
这样已经配过卡的用户升级后不会看到空白首页。

## 9. 与 mod31 那套换肤脚本的关系

`archive/legacy-mod31-scripts/` 里的 `theme.py` / `drawables.py` / `settings_layout.py` / `smali_patch.py`
是针对 **3.2.329** 基线的整套纸色重设计（连 `v5.smali`、`y2.smali` 这种混淆代号都对得上那一版）。
本项目基线是 **3.2.340**，这些脚本里的锚点（常量、方法体、版本串）大量对不上，
强行跑会在 `sub1` 里静默 MISS 或改错位置。所以：

- 不参与构建；
- 视觉只做在"我们自己画的东西"上（卡片区、添加面板、管理页）+ 待机页布局里显式写的颜色；
- 全局换肤留作后续独立任务（需要先逐一标注 `x2.draw()` 的 6 处 `setColor`，见旧 `卡片桌面-批3.md` 的教训）。

## 10. 首页版式参考 carlink：抄哪一层、不抄哪一层

用户的要求是"首页布局参考 carlink，首页背景 UI 保留 carlife 风格"，所以要把"版式"和"皮肤"分开看。

**抄的（版式 / 信息层级）**

- 一行等宽的竖卡，卡片本身是主要视觉单元（不是一排小图标）
- 卡内从上到下的固定层级：`// 序号` 眉标 → 图标 → 名称 → 副行 → 细分隔线 → 状态 → 版本号
  - 状态语义沿用 carbox：`● 运行中`（用强调色）/ `○ 就绪`（muted）/ `未安装`（danger）
  - 序号从 1 起、两位补零，让"顺序"在界面上可读
- 连接卡视为"第一张卡"，信息层级与 app 卡对齐（眉标 `// CARLIFE` + 同样高度）

**不抄的（皮肤 / 结构）**

| carlink 的做法 | 这里的做法 | 为什么 |
|---|---|---|
| 纸面 `#F9F8F5` + lime `#FFFA00` | 深蓝玻璃 `#B30E1C33` + `#4DA6FF` | 背景是 CarLife 的深蓝蓝图，卡片必须同族；纸面卡会像贴在别人界面上的贴片 |
| 等高线线稿 `EfArtwork.contours` | 用 CarLife 自己的待机蓝图 | 用户明确"背景 UI 保留 carlife 风格"；两套背景叠一起必定脏 |
| 顶部 `// INTERCONNECTION / 车机盒子 / 设置 / 关闭` | 不加标题条 | CarLife 有左上三键（电源/首页/齿轮）+ 右上协议票签，再加标题会抢位置 |
| 纸箱线稿 `crateArt` 当卡内主图 | 直接用应用图标 52dp | 卡片内容是第三方 app，图标本身就是最好的识别物；线稿只适合少数固定卡 |
| 固定 4 张卡、固定宽高 | 格数按屏宽算（3~6），卡片高按屏高收缩 | 车机 640×360dp，写死 4 卡 × 256dp 在窄屏上会被裁 |
| `EfCutDrawable`（切角） | 直角 + 1px 细边 | CarLife 全站都是直角块，切角是 carlink 的识别特征，混用会两头不像 |

**等宽这件事必须由代码保证**：xml 里给连接卡写 `148dip` 只是兜底，真正生效的是
`BoxDesktop.sizeConnCard()` 覆盖的 `LayoutParams(width, height)`。
只要连接卡和 app 卡不是同一组数值，"一排卡"立刻散掉 —— 这是本版最容易在低分辨率上翻车的点。

**为什么卡片高一屏只放一行**：竖卡的信息量（眉标/图标/名称/副行/状态/版本）决定了它至少要 220dp 高，
360dp 高的车机屏放两行就必然裁切。宁可一行 + 翻页，也不要"看起来更多、实际被切掉"。

## 11. 皮肤回到 endfield dark，以及它带来的两个连带 bug

用户之前用 endfield 技能做过整套（`整套UI-endfield-dark.md`：ground `#171A1C` / panel `#1F2326` / signal `#B8FF3D`），
本版把这套 token 用到卡片区与地面，而**不是** carlink 的纸面，也**不是** CarLife 原来的深蓝蓝图。

接入方式沿用旧工程已经跑通的机制，不重新发明：

- 地面 = `drawable-nodpi/terrain_map.jpg`（离线生成的 1600×720 等高线）+ `Extras.installBackdrop()` → `BoardBackdrop`
- 位移 = `connection_mode` 变化时 −160 / 0 / +160，图比屏宽多 320px 所以永远不露边
- `statusPanel` 的背景会被 app 自己重设，所以 `OnPreDrawListener` 守护必须保留（旧 bug 复现过）

**连带 bug 1：卡片图标被染成白方块。**
`Extras.installBackdrop()` 里的 `tintIcons(panel, 0xFFE8EEF4)` 会递归 statusPanel 下所有 `ImageView` 并套 `SRC_IN`。
我们的卡片图标是**应用自己的图标**，一染就成纯白（截图里 Free Auto 变成白圆角方块）。
修法：卡片根 `setTag("cfl_box_card")`，`tintIcons` / `inkIcons` 遇到该 tag 整棵跳过。
注意 tag 字面量在 `BoxDesktop` 与 `Extras` 各写一份 —— 默认包的类不能被跨包 import，只能靠注释约束一致。

**连带 bug 2：右上票签变成空胶囊。**
`tidyHeaderStub()` 在待机（搜索/等待）时把 `tvProtocol` / `tvFps` 设 GONE，但 `headerBar` 还在，只剩一个空的小胶囊。
按"宁可整块不显示，也不显示半截"的原则，待机时把整条 `headerBar` 一起 GONE；连上之后再显示。

**顺带记一笔**：`bash build.sh hotfix 673` 曾被 `[ "$SUFFIX" = "merge" ] && SUFFIX=...` 在 `set -e` 下静默退出（条件为假返回 1），
已改成 `if`。这类"条件表达式当语句用"的写法在本工程里一律避免。

## 12. 首页三种模式都要有卡片：形态为什么要分两套

设置里「首页布局」有 **滑动 / 左侧 / 简约** 三套，三份布局同时 include 在 `statusPanel` 里、由代码切可见性。
第一版只给「简约」做了卡片，切过去另两套就是空白 —— 这不是"少画一个壳"，是功能在两套布局里不存在。

**宿主不能共用一个 id。** 三套布局同时存在于视图树里，`findViewById` 只会返回第一个匹配，
所以每套布局的宿主必须各带后缀：`desktopAppGrid` / `desktopAppGridSwipe` / `desktopAppGridSide`，
`BoxDesktop.collectHosts()` 把它们收集起来，同一份数据渲染三份。切换布局时不用重画，代价是多建十几张卡（图标位图共享）。

**形态分两套是因为空间不同，不是为了"多样性"：**

| | 简约 | 滑动 / 左侧 |
|---|---|---|
| 可用横向空间 | 连接卡右边整条 | 滑动：右侧 186dp 窄带；左侧：主内容右边约 170dp |
| 卡片 | 竖卡 157×248（能放"眉标→图标→名称→包名→状态→版本"六层） | 紧凑卡 170×96（只放"图标 + 名称 + 序号·状态"） |
| 一页数量 | 2~4 张 + 「+」 | 2~3 张 + 「+」 |

一致性靠**同一套 token、同样的点击/长按行为、同样的序号语义**保证；装不下的层级就不塞，
而不是把竖卡硬压进 170dp 宽再让文字换行。

**滑动模式为什么给 `swipeRow` 加 `paddingEnd=186dp`：** 三页内容是 `gravity=center` 的全屏布局，
卡片列叠在右边缘必然压住标题（第一版就是这样，`// 01` 卡直接盖在"WLAN 直连"上）。
加 `paddingEnd` 后可用宽度变窄，`center` 会自然在剩余区域重新居中 —— 不用改三页的任何内部结构。

**每套布局都有自己的翻页条**（`desktopAppPager{Swipe,Side}`），
`bindPager(a, grid, key, pages)` 按后缀取控件；`page` 是共享的单变量，切布局时 `clamp` 回合法页。

## 13. 首页三档切换：复用 app 的导航点击，而不是自己写切换

3.2.340 原版的「无线 / 有线 / 直连」只在**左侧布局的导航**（`sideNavWifi` / `sideNavCable` / `sideNavP2p`）里有入口，
简约首页没有；第一版合并后首页就只剩连接卡，切换入口消失了。

**没有自己实现切换的理由**：切换连接方式不是一个 preference 的写入，它牵动 `LinkService`、待机图层、
背景平移（`BoardBackdrop` 按 mode 位移）、进度状态机与 7 个步骤点。这些都在 `ra`（presenter）里，
由 `CarlifeActivity` 构造时创建、并在构造里给三个导航项绑定了 `ma`（OnClickListener）。

**做法**：三套布局同时存在于 `statusPanel` 的视图树里，`sideNav*` 已经被绑定过，所以首页的新按钮
只需要 `sideNavXxx.performClick()` —— 与用户在左侧布局点导航完全等价。新类 `BoxModeSwitch` 只负责
画当前项（chip 底 + signal 字）和转发点击，再加 1 秒轮询 `carlife_settings.connection_mode` 跟随高亮。

**改布局结构的风险评估**：要在底部加一行，`homeSimpleHost` 必须从横向改成纵向（内部再包一层横排）。
先查了 `ra` 对这个容器的用法：只是 `findViewById` 后存进字段（`iput-object v3, Lra;->d:Landroid/view/View;`），
不做层级假设，所以改 `orientation` 安全。所有原有 id 一个没动。

**踩到的**：`BoxModeSwitch` 第一版里多写了一个 `**/`（注释残片），javac 直接报错 —— 这类手误在
"写整文件"时最容易出现，所以本工程的构建是 fail-fast 的，编译不过就不会打出包。

## 14. 三键合胶囊、以及"设置页版本号对不上"

**三键从左上横排改成右上竖胶囊。** 原版 `actionDock` 是 `start|center|top` 的横排三格（52dp/28dp 图标），
在 1280×720 上占掉左上整条，与右上票签一左一右夹着标题。改成 `end|center_vertical` 后，
右侧只占 48dp×152dp（72×228px），竖排三格、格间 1dp rule、容器 `#1F2326` + 1px `#323A3F`。

没有做圆角：endfield 的规则是"radius 一律 0"，"胶囊"在这里读的是一个整体块 + 细边。
如果以后要真圆角，只改 `bg_dock_panel.xml` 的 `<corners>` 一处即可，其余不动。

**图标从 28dp 收到 22dp**：48dp 格里放 28dp 图标四周只剩 10dp，竖排三格会显得挤；
22dp 是"能看清 + 不顶边"的折中。

**设置页版本号对不上**：设置页底部那行是 `w5.smali` 里写死的字符串 `3.2.340 (657)`，
而包版本随 `version.txt` 增长 —— 打着打着就变成"首页 684、设置页 657"。
现在 `inject_hook` 里用正则按 `VCODE` 重写这一处（`base/smali/w5.smali` 全库唯一出现），
顺手把它纳入构建；以后版本号只有 `version.txt` 一个来源。

## 15. 改名、隐藏、以及「+」为什么不能占一整格

**改名不能只靠 EditText。** 这台车机（1280×720 投屏端）没有软键盘，`EditText` 弹出后是空的、
打不进字 —— 功能等于不存在。所以 `BoxRename` 里给了 12 个点选常用名（投屏/盒子/导航/音乐/视频/电话/
设置/文件/浏览/地图/语音/相机），点一下填进输入框、再点保存；输入框仍保留给有键盘的设备，
留空即回退系统应用名。同时`input.requestFocus()` 必须去掉：车机软键盘常是全屏，一弹就把对话框整个遮住。

**改名只影响显示**：`BoxCard.alias` 为空时回落到 `PackageManager` 的应用名，所以应用改名/升级图标后
卡片依然跟着变；只有用户明确改过的那张才固定成别名。

**隐藏 ≠ 移除。** `enabled` 字段从第一版就在，但没有 UI 用不到它。现在管理页每行一个「隐藏/显示」：
隐藏后首页不再显示这张卡，但配置、顺序、别名都留着；列表里标 `· 已隐藏`，按钮变 lime 的「显示」。

**「+」从整格缩到 96dp 方块。** 原来它和 app 卡同尺寸（157×248），只有两张卡时首页右侧像空了一半，
用户的原话是"占据过大空白无用"。它是入口不是卡片，所以现在与卡片行同高、垂直居中的小方块，
"等宽卡"的节奏反而更清楚（卡就是卡，加号是加号）。

**管理页一行的宽度账**（1280×720 ⇒ 853dp，左右各 40dp 边距 ⇒ 773dp 可用）：
图标 40 + 名称/明细（weight） + 改名≈52 + 隐藏≈52 + ↑ 30 + ↓ 30 + 移除≈52 ≈ 256dp，
剩余 500dp 给名字，长的包名与 Activity 名两行也放得下。

## 16. 系统 Toast、两处运行时设色，以及一个把滑动页搞空白的坑

**系统 Toast 换掉。** 系统 Toast 由系统主题决定样式（浅色圆角胶囊），挂在自己的 WindowManager 窗口上，
颜色与位置都改不了，跟这套深色直角 UI 完全不是一路。`BoxToast` 改成在 decorView 底部加一个自绘条：
`#1F2326` 底 + 1px `#323A3F` 边 + ink 字，2 秒自收，全局只有一个实例（连续操作时只换文字）。
13 处 `Toast.makeText(...)` 全部替换。

**两处颜色只能运行时刷。** `swipeDot0..2` 与 `sideNavWifi/Cable/P2p` 的底色、文字色是 app 在
`setBackgroundColor` / `setTextColor` 里设的，改资源改不到。所以在 chrome ticker（600ms）里加
`paintSwipeDots()` 与 `paintSideNav()`，按 `carlife_settings.connection_mode` 上色 ——
与 app 的设色是"谁最后写谁赢"，ticker 每 600ms 覆盖一次，用户看到的是我们的配色。

**踩的坑：`swipeRow` 上加 `paddingEnd` 会把滑动页变成空白。**
第一版为了让卡片列不压住页面内容，给 `swipeRow`（三页的横向容器）加了 `paddingEnd=186dp`。
结果切到滑动模式后整屏只剩背景和卡片 —— 因为 app 翻页是靠 `swipeRow` 的横向滚动实现的，
padding 改变了滚动坐标，页面直接滚到了空白区。
正确做法：padding 加在**三个页面各自**身上（`swWifiPage` / `swCablePage` / `swP2pPage`），
内容在各自宽度里重新居中，`swipeRow` 的滚动几何一点不动。
同时把卡片列的 `marginEnd` 从 24dp 提到 78dp，避让右侧 48dp 的胶囊 —— 之前卡片右边缘正好压在胶囊上。

**一次环境事故**：设备上应用被卸载后再 `install -r`，`pm path` 有包、`dumpsys` 有 MAIN/LAUNCHER 条目，
但 `am start` 报 `Activity class does not exist`、`resolve-activity` 返回 none。
`pm install-existing` 也救不回来，只能 `pm uninstall` + 重新 `install`；
重装后 app 会重新弹录音/位置权限（数据与授权都被清了）。这类"装了但组件不认"的状态不是包的问题，
诊断顺序：`pm path` → `dumpsys package` 里找 MAIN 条目 → `cmd package resolve-activity` → 卸载重装。

## 17. 设置页：改颜色容易，"选中态"差点被改没

设置页原本是**深蓝玻璃**风格：整屏铺一张蓝壁纸（`bgWallpaper`）+ 半透明玻璃面板（`bg_glass_panel`
`#94101826`）+ 彩色渐变图标 + 12~18dp 圆角。统一到 endfield 的路子分三层：

1. **资源层**：`bg_glass_panel` / `bg_glass_card` / `bg_nav_item` / `bg_mode_btn_on` / `bg_ric_*` 等
   6 个 drawable 换色；所有 `android:radius` 归 0；图标从渐变改成实色（蓝 `#3B74E6` / 紫 `#7B5CE6` /
   绿 `#1FA774` / 橙 `#E08A2C` / 灰 `#6B7280`）——保留色相是为了五个栏目能一眼分开。
2. **布局层**：`activity_settings.xml` 167 处硬编码色按 8 组映射统一（浅白字→`#EDEDED`、
   蓝灰次要字→`#A3A3A3`、白 10% 底→`#2A3034`、蓝/紫强调→lime、红→`#FF6B6B`）。
3. **运行时层**：`bgWallpaper` 换成地形图并压暗；`statusPill`（未连接胶囊）改成 chip 底直角；
   左栏当前项补 lime 字。

**关键取舍：胶囊按钮没有跟着改。**
第一版把设置页里所有"带背景的 TextView"统一刷成 chip 底 + RULE 边，结果 `v692` 截图里
「直连 / 滑动 / 自动 / 返回音乐导航卡片首页」和未选中的「无线 / 左侧 / 简约」长得一模一样 ——
因为 app 是靠**换背景**（白边胶囊）来标记选中的，统一刷等于把选中态抹掉。
试过 `GradientDrawable` 反射读 `mFillPaint`/`mStrokePaint` 来区分选中与未选中，但 API 28+ 的
hidden API 限制会拦这条路，风险高于收益。最终让按钮保持白边胶囊（它还承担"选中"语义），
只把形状/底色统一。

**左栏当前项只有"连接"是绿的**：app 切换栏目时只 `setSelected(true)`（触发 `bg_nav_item` 的
选择器换背景），没同步文字色，所以除首屏外都是灰字。`paintSettingsNavSelection()` 在 ticker 里
按 `item.isSelected()` 补 lime，且只有颜色真的变了才 `setTextColor`（避免每 600ms 触发重绘）。

## 18. 卡片改横排：三次改宽度才把"内容被裁"解决

原来：简约模式是横排一排卡，滑动/左侧模式是右侧一列 170×96 的竖卡（图标 + 两行文字）。
统一成**方形图标卡横排**（96dp，图标 + 一行名称，一排 3 格 = 2 张卡 + 「+」）后，宽度账必须重算：

| 模式 | 可用宽 | 卡片带 | 内容剩 |
|---|---|---|---|
| 滑动 | 853 | 304 + 78(胶囊) = 382 | 471dp（内容 `paddingEnd` 从 200 提到 382） |
| 左侧 | 853 − 230(左栏) = 623 | 268 + 78 = 346 | 277dp（卡降到 84dp） |

**踩了两个坑，都是"固定宽度"引起的：**

1. `swipeRow` 上加 padding 会把三页滚到空白（上一批已经踩过，这次是页面内元素）。
2. 滑动页的进度行原本是 `260dp` 固定宽（左文字 + 右文字）。内容区缩到 471dp 后
   "等待手机加入 / 已等待 N 秒"被压成"1加入 / 已"——第一版把它改到 `330dp`，结果文字**整行消失**；
   第二版改成 `fill_parent` + 左右 24dp 边距 + `maxLines=2` 才正常。
   教训：这种"左右两段文字 + 中间条"的行，宽度必须交给父容器，不能写死。

**左侧模式一开始把卡片整个弄没了**：我给内容容器加了 `paddingEnd=330dp`，
但那个容器的父级是 `width=0dp + weight=1` 的横向 LinearLayout —— padding 让它的最小宽度需求超过
剩余空间，卡片列被挤成 0 宽，直接不可见。正确做法是让 `weight=1` 自己分剩余宽度，
卡片尺寸按模式区分（左侧 84dp，滑动 96dp）。

副标题在左侧模式（277dp）刚好一行到卡片边缘，没有重叠；再窄就会压字，所以 84dp 是这条线的下限。

## 19. 卡片放大 + 干掉「＋」占位 + 长按加卡

**为什么要「＋」占位不可取**：它是"还没加满"的可视化，但代价是每页少放一张卡，
而且首页右侧常驻一个和卡片等大的空格子，看起来像没加载完。现在入口改成**长按**：
长按任意卡片 → 菜单第二项「添加卡片」；长按卡片区的空白同样打开添加面板
（`grid.setOnLongClickListener`，新装/删空后仍能加）。

**卡片尺寸这条路走了三版才稳：**

| 版本 | 简约 | 滑动 | 左侧 | 结果 |
|---|---|---|---|---|
| v699 | 140dp（slots 上限 6） | 96 方卡 | 84 方卡 | "太小，不好点" |
| v700 | slots 上限 4（199dp） | 156×132 | 132×118 | 第 4 张被胶囊压住 |
| v702 | slots 上限 4，扣 140dp | 同左 | 同左 | 卡 164×247dp，不压胶囊 |

**`CAPSULE_DP` 为什么是 140 而不是 78**：卡片行是**居中**的，扣 78dp 只能让"右边界不越过胶囊"，
但居中的行为会把这 78dp 平分到两侧 —— 每侧 39dp，右侧仍然差 15px。
扣 140dp 后行宽 690dp，居中后右边界 771dp，离胶囊（782dp）还有 11dp 余量。
这和"卡片行靠左 + 右侧留白"是两种做法，选了居中是因为连接卡在左侧、卡片居中时整排视觉平衡。

**方卡内元素跟着放大**：图标 36→54dp、名称 10→12sp、内边距 6/8→10/14，
否则大卡里漂着一个小图标，看着像没渲染完。

## 20. 自适应填充：卡片少的时候应该变大，不是缩在左边

固定宽度（简约 164dp、滑动 156dp）在"卡少"时很难看：只有 2 张卡时右边空着一整格，
看起来像没加载完。改成**按本页实际张数均分可用宽度**：

| 场景 | 格数 | 卡宽 |
|---|---|---|
| 简约：连接卡 + 3 张卡 | 4 | 164dp |
| 简约：连接卡 + 1 张卡 | 2 | 239dp（实测） |
| 滑动：2 张卡 | 2 | 156dp |
| 滑动：1 张卡 | 1 | 200dp（实测），高度 132→153dp |

**两个边界**：
1. 简约的"格数"要把连接卡算进去（它总是第一格），所以 `cells = min(cards + 1, slots(a))`；
   不这么算会在 3 张卡时按 4 格排，右边再空一格。
2. 单张放大要有上限（`baseW + 52`）：内层是 `wrap_content`，不设上限时一张卡会横到内容区里去。

## 21. 卡片复刻 carlink + 连接方式改成点选

**卡片结构对齐 carlink**（`shots/ref_carbox.png` 是参照）：编号 → 大图标 → 英文小标签 → 大名称 → 副标题 → 分隔线 → 状态 + 版本。
具体数值：图标 52→76dp、名称 14→19sp、图标与名称之间补一行 `DEFAULT`（第一张）/ `0N / LINK`（其余）。

**连接方式不再横滑**：
- 底部三个指示点换成「无线 / 有线 / 直连」文字按钮，点击转发到 app 自己的 `sideNav*`（`BoxModeSwitch` 扩成多组按钮）。
- `swipeRow` 上挂 `OnTouchListener`，只吃掉横向 MOVE（>24dp 且 |dx|>|dy|），纵向与点击不受影响。
- 再加一层保险：`syncSwipePages()` 按 `connection_mode` 只让当前页 VISIBLE，其余 INVISIBLE。
  锁掉横滑后右侧会一直露着下一页的半截标题（"有线"/"USB: AUA"），看着像渲染残影，隐藏最干净。

**踩的坑：删掉 `swipeDot0..2` 直接让 app 启动崩溃。**
`FATAL EXCEPTION: ra.<init>(SourceFile:87) → findViewById(...) must not be null`。
CarLife 的 `ra` 类在构造时对这三个指示点做非空断言，我把它们换成文字按钮后整页起不来。
修法：把三个点原样加回（`visibility="gone"`），文字按钮并列放在同一个容器里 —— 布局里"看似没用的 View"可能是代码的硬依赖。

## 22. 卡片加信息层次，长按面板改成列表

**卡片**（对照 `CRATE / 02` 那张参照图）：`// 01` → 76dp 图标 → 分隔线 → `CRATE / 01` → `01 / DEFAULT` → 22sp 名称 → `应用真名 / 包名末段` → `○ 就绪` → 12sp 版本号。
副标题取的是 `PackageManager.getApplicationLabel()`（应用真名）+ 包名最后一段，所以
carbox 显示 `carbox / carlink`、Free Auto 显示 `Free Auto / car` —— 比只写包名有用，也能看出别名改了没。

**长按面板**：原来六个操作挤成一排 `重命名 添加卡片 左移 右移 移除`，车机上每个目标不到 30dp 宽。
现在是 470dp 宽的列表，每行 44dp：`序号 + 文字 + ›`，移除用 danger 色单列，底部「管理全部卡片 / 取消」分列左右。

**面板为什么套 ScrollView**：第一版内容高度 6×48 + 头部 ≈ 560dp，而屏幕只有 480dp，
底部「管理全部卡片 / 取消」直接被切掉。现在行高压到 44dp、标题 24→20sp、文案去掉补语，
总高约 430dp 一屏放得下；同时外面套一层 ScrollView 并把窗口高固定到 452dp 与屏高 94% 的较小值 ——
以后再加操作行也不会被切。

## 23. 设置页两级导航：四个分组 + 顶部小功能

原来左栏平铺 7 项（连接 / 画质与性能 / 显示与壁纸 / 语音与音频 / 按键 / 日志 / 声明），
一屏放不下也不成体系。现在：

| 左栏分组 | 组内 tab |
|---|---|
| 全局设置 | 显示与壁纸 · 按键 |
| 高级功能 | 画质与性能 · 日志 |
| CarLife 设置 | 连接 · 语音与音频 |
| 关于 | 声明 |

**做法上不动 app 的切换逻辑**：原来 7 个 nav item 只是设成 `gone`，仍留在视图树里，
点 tab 或分组时对它们 `performClick()` —— 页面切换、滚动位置全由 CarLife 自己处理。
`SettingsNav` 只管三件事：画分组标题、重建顶部 tab、转发点击。

**两个坑：**

1. **改 `layout/activity_settings.xml` 完全不生效。** 资源目录里还有 `layout-v21/activity_settings.xml`，
   设备 API ≥21 只认 v21 那份。第一次改完装机，左栏还是 7 项，查了半天气才想到版本目录。
   现在两份都改（保持一致）。
2. **顶部 tab 能看见但点不动。** tab 行写在 `statusPill` 之后、`pageConn` 之前，
   而 `pageConn` 是 `fill_parent` 的 ScrollView（`paddingTop=92` 只是内边距，View 本身铺满全屏），
   在 FrameLayout 里后添加的子 View 会盖住先添加的触摸区域。
   加 `android:elevation="8.0dip"` 让 tab 在绘制与触摸顺序上都排到最上面才生效。
   顺带把 tab 点击也补了 `paintHeads()`，否则点 tab 后左栏分组的 lime 高亮会丢。

## 24. 设置分组定稿：悬浮球单独成页（merge715）

按内容而不是栏目名重新归组，最终四组：

| 左栏分组 | 组内 tab |
|---|---|
| 全局设置 | 显示与壁纸 |
| 高级功能 | 悬浮球 · 日志 |
| CarLife 设置 | 画质与性能 · 连接 · 语音与音频 · 按键 |
| 关于 | 应用信息 |

两个调整的由来：
- **画质与性能**（渲染后端 / 分辨率 / 视频解码）属于 CarLife 自身能力，不是"高级调试"，归 CarLife 设置。
- **按键**（方控 / 触发时机 / 11 键映射）也是 CarLife 的交互配置，同样归 CarLife 设置。

**悬浮球原本混在「显示与壁纸」页里**（和壁纸、投屏统计条、状态栏显示在同一屏），
但它属于进阶功能。做法是把那 35 行 XML（启用 / 大小 / 投屏首页隐藏）整块剪出来，
放进新的 `pageFloat` ScrollView，再用一个虚拟 tab id `FLOAT` 指过去。

**`pageFloat` 不归 app 管**：它没有对应的 nav item，`clickNav` 里对 `FLOAT` 走自己的分支 ——
先隐藏 7 个原生 page 再显示 `pageFloat`；切到别的 tab 时反过来把 `pageFloat` 收起。
这样两套可见性不会打架。

## 25. 本地壁纸：自建文件选择器 + 三个连环坑

**需求**：壁纸不要靠手机扫码，直接用车机上的图片。因为是车机（没有文件管理器，SAF 选完还要跨进程读 Uri），
所以自己写了 `BoxWallpaperPicker`：遍历文件系统、只列图片、带缩略图，选中写 `carlife_settings.box_wallpaper`，
`BoardBackdrop` 下次构造直接解这张图（大图按 2400px 宽采样，2G 机器不能整张进内存）。
自定义壁纸不做连接模式的横向平移，否则会切掉构图。

**坑 1：`applyBackdrop` 被调用两次 → 两个 preDraw 监听互相顶 → 每帧重设背景。**
`installBackdrop` 里 onCreate 一次 + 600ms 后一次，每次都 `new BoardBackdrop` 并注册监听器。
两个监听器各自持有不同实例，都认为"背景不是我"→ 轮流 `setBackgroundDrawable` → 触发新的 preDraw → 死循环。
logcat 里 `backdrop stolen -> restore` 刷了 **1375 条**，主线程被占满，点齿轮毫无反应。
修法：`applyBackdrop` 里判断 `panel == backdropHost` 就只 `reload()` 不重复注册；监听器里加 800ms 节流。

**坑 2：给 `statusPanel` 设了 tag。** 初衷是标记"已挂载"，但 app 也可能用 tag 做缓存查询 —— 改用静态字段
`backdropHost` 比较，不再碰 View 的 tag。

**坑 3：`NoClassDefFoundError: LBoxWallpaperPicker;`。**
新类 `BoxWallpaperPicker` 放在默认包（要调 `Extras.refreshBackdrop`，命名包引不到默认包），
但 `build.sh` 只把白名单里的 smali 搬进 `proj/` —— 新类没在名单里，dex 里根本没有。
加了 `cp probe_out/smali/BoxWallpaperPicker*.smali proj/smali/`。

**坑 4：布局用了不存在的图标 `@drawable/ic_cat_about` → 整个设置页 inflate 失败。**
表现是"点齿轮没反应"，logcat 里是 `Resources$NotFoundException: drawable/ic_cat_about`。
换成不依赖图标资源的文字标识（IMG）。

## 26. 去掉页面重复大标题

设置页顶部已经有 tab 表明"当前在哪一栏"，每页再顶一个 20sp 大标题（`tvConnTitle` / `tvVehicleTitle` …）
就是同一句话说两遍，还占掉 30dp 高度。现在把 7 个页面级标题设成 `gone`，
页面顶部让位从 92dp 收到 **56dp**，正文第一个分节标题（"壁纸" / "渲染方式" …）直接贴着 tab 下方开始。

只隐藏**页面级**标题，页内的分节标题（`tvRenderBackendTitle` / `tvDecoderListTitle` 等）保留 ——
它们承担分组语义，不是重复。

## 27. 从设置页回首页会闪一下蓝色

app 回到待机时会把自己的蓝色待机背景设回 `statusPanel`，我们靠 `OnPreDraw` 检查并挂回。
之前为了躲掉"两个监听器互顶"的死循环，这里留了 800ms 节流 —— 代价就是从设置页返回时，
下面那层蓝色背景会露出来将近一整秒。

修掉双监听器之后（见 §25 坑 1），**只挂一个监听器就不会自激**：挂回之后 `getBackground() == bd`，
下一帧不进分支。所以节流可以直接去掉，被换掉的当帧就盖回来。
实测：返回首页后 `backdrop stolen` 计数全程为 0，200ms 截图已是等高线。

## 28. 清理：蓝色待机背景连根拔掉 + 死代码

**蓝色背景不是我们的代码画的**，是 app 的资源 `@drawable/bg_indigo`（4 层蓝色渐变：`#16324f` 底 +
三个蓝色径向光晕），被 `activity_main` 的根 FrameLayout 和 `statusPanel` 同时引用。
之前一直靠 `BoardBackdrop` + `OnPreDraw` 在运行时把它盖掉 —— 盖得掉，但任何一帧没盖住就露蓝。

现在直接把这个 drawable 换成打包的等高线位图：

```xml
<bitmap android:src="@drawable/terrain_map" android:gravity="fill" />
```

于是 app 不管从哪条代码路径 `setBackgroundResource(R.drawable.bg_indigo)`，画出来都是等高线。
运行时抢占降级成"锦上添花"（用于自定义壁纸与模式平移），不再是唯一防线。

**顺手删掉的死代码**（都已无调用点）：

| 删除 | 原因 |
|---|---|
| `buildSquareAdd()` / `buildAddCard()` | 「+」占位卡早已取消，改成长按添加 |
| `ADD_CARD_DP` / `COMPACT_W_DP` / `COMPACT_H_DP` | 卡片尺寸改由 `SQUARE_*` + 自适应计算 |
| `Extras.hookModeShift()` | 空方法，注释都写着"不挂任何 listener" |
| `Extras.paintSwipeDots()` | 指示点 `swipeDot0..2` 已被文字切换器取代并隐藏，上色是空转 |

实测：启动与"设置页返回首页"两种路径下 `backdrop stolen` 都是 0，无蓝底、无闪烁、无 `Resources$NotFoundException`。

## 29. 一级标签立即高亮 + 启动行为（默认卡片 / 到点退出）

**标签要高亮两帧才出来**：`SettingsNav.install` 用 tag 挡重复，而它第一次跑的时候设置页往往还没显示，
`paintHeads()` 打在一个不可见的视图上，等用户真进设置页就没人再刷了 —— 表现是左栏四个分组全是灰白字，
点一下才变 lime。改成幂等：绑定/首次构建仍只做一次，**高亮每次可见都重刷**。

**启动行为**（全局设置 → 第二个 tab）：
- `开机自动启动卡片`：启动后自动拉起默认卡片对应的 App
- `默认启动卡片`：从已添加的卡片里选
- `到点自动退出`：默认卡片不是本应用时，拉起它之后 N 分钟（0/1/3/5/10）关掉 CarLife

`BoxBoot.apply()` 延迟 6s 执行（等首页与权限就绪），拉起目标后按设定时间
`finish()` + `killProcess(myPid())`。

**两个坑：**

1. **功能写完完全不执行** —— 我在 `Extras.handleLaunchIntent()` 里调了 `apply()`，但那个方法根本没被注入到
   `CarlifeActivity.onCreate`（注入点只有 `installBackdrop` / `BoxModeSwitch.attach` / `BoxDesktop.attach`）。
   补进 `build.sh` 的注入串才跑起来。**"改了代码"和"代码会执行"是两件事**。
2. **杀自己之后系统又把它拉起来 → 死循环**。CarLife 是投屏入口，有服务/广播盯着，`killProcess` 后
   几秒内就会以新 pid 复活；而 `applied` 是静态标记，新进程里自然重置 → 又去启动目标 App、又到点自杀。
   改成把"上次执行时间"落到 `carlife_settings.box_boot_last`，**10 分钟内不重复**。

## 31. 断连后"最后一帧"卡住的排查记录

现象：手机端中断无线连接，车机长时间仍显示最后一帧投屏画面。

**已排除的（都不是我们的锅）：**

1. `BoardBackdrop` 透出画面 —— 地形图 1600×720、屏幕 1280×720，`draw()` 里
   `scale = h/mapH = 1`、`dw = 1600`，三种模式的 `shift` 只会是 0 / −160 / −320（都 ≤ 0，
   注释里写死了"只能往左平移，否则左侧露黑边"），所以图**永远是满屏不透明**。
2. `clearStatusPanel()` 把面板背景清透明 —— 它**没有调用点**，是死代码，已删。
3. 我们的 tint / ticker —— 只改文字颜色与 typeface，不动 surface，也不动 panel 可见性。

**布局注释里写着根因的一半：**

```xml
★ GLSurfaceView 全程 visible，Surface 不随连接状态反复 GONE/VISIBLE 重建。
  原先 gone → visible 会重建 EGL 上下文……未连接时由下面的 statusPanel 全屏覆盖。
```

投屏层永久可见，靠 `statusPanel` 覆盖。而 `statusPanel` 的显隐由 `CarlifeActivity.m()` 决定：

- 4840 行：`Lq;->l` → `setVisibility(0)`（显示待机页）
- 4470 / 5038 行：`setVisibility(8)`（连接中藏起来）
- 显示分支前面有 `iget-boolean ->j:Z` / `if-eqz` 之类的前置条件

**实测到的正常态**（未连接）：

```
CarLifeLink: fps=[-- fps] status=[正在搜索手机…] panelVis=0 surfaceVis=0
```

面板是可见的，待机页正常。所以"卡最后一帧"= 断连瞬间 `m()` 没把面板放回来，
而 `fps` / `status` 两个文字如果此时也不更新，从外部就完全看不出它已经断了。

**当前动作**：`Extras.traceLink()` 只在 fps / 状态文案 / 面板可见性**发生变化**时打一条
`CarLifeLink` 日志（不刷屏）。拿到了断连时的真实序列，才能决定补偿信号是 fps 停更还是别的
—— 盲目按"fps 4 秒不变"去拉面板，万一 app 的 fps 本来就不是每秒更新，就会把正常投屏盖住。

## 32. 应用图标：蓝色 → 黑灰

`ic_launcher.png` 四个密度（mdpi/hdpi/xhdpi/xxhdpi）统一处理：

- 蓝底 `#0B8CE8` → 黑灰 `#33383D`（与 UI 的 `#2A3034` chip / `#323A3F` rule 同族，比 chip 略亮一档，
  缩到 48dp 桌面图标时不糊成一块）
- 白 C 保留（阈值 r,g,b 均 > 210 的像素不动），圆角透明区不动
- 抗锯齿边缘会变成灰白过渡，属于预期（原图蓝白过渡本来就有）

核对方式：`zipfile` 读回 APK 内的 `res/drawable-xxhdpi/ic_launcher.png`，角落像素 = `(51,56,61)`，
即 `#33383D`。注意本机 MSYS 的 `unzip -l` 对这个 apk 不出任何内容（不是空包），列内容要用 python zipfile。

## 33. 启动行为：挪到「高级功能」+ 卡片化 + 支持本机

1. **分组**：`GROUPS` 里 `BOOT` 从 `grpGlobal` 挪到 `grpAdvanced`，现在高级功能 = 启动行为 / 悬浮球 / 日志。
2. **卡片化**：原来三项挤在一张 `bg_glass_card` 里靠分隔线区分，改成**各自一张卡 + 8dp 间距**，
   点哪张改哪项，加新项也不会挤成一团。
3. **默认卡片支持本机**：候选弹窗置顶加「CarLife 车机端」，`K_PKG` 存本包名。
   - `apply()` 里本机直接 return —— 不跳转（CarLife 本来就该留在前台），自然也不会触发退出
   - 选中本机时「到点自动退出」显示 **本机不退出**（灰色），而不是继续显示灰色的「1 分钟」
     —— 后者会让人以为 1 分钟后真会退出

**踩的坑**：`re.sub` 的替换串里带 `\u203a`（页面文案的 `›`）会触发 `bad escape \u`，
因为 replace 串也会走转义解析；改成 `lambda m: page` 传入就好了。第一次跑时异常中断，
导致后面 `GROUPS` 的 replace 压根没执行（第 26 行仍是旧值），要重跑。

## 34. 启动行为：横向三卡 + 语义改为「互联接管即退」

**布局**：三项从竖排卡片改成一行三张等宽卡（`weight=1`，卡间 10dp，卡高 182dp），
卡内竖向排布：36dp 图标块 → 标题 14sp → 说明 11sp（`weight=1` 撑开）→ 底部当前值 15sp。
间距/图标尺寸对齐 carlink 启动器（8–12dp gap、28–52dp 图标）。

**语义**：原来"到点退出（1/3/5/10 分钟）"改成 **「互联接管即退」开关**：
用户点了 CarPlay/HiCar/音乐把 CarLife 挤到后台 → 5 秒后断开互联并退出。

三个保护条件：
- **投屏进行中不关**：`statusPanel` 为 GONE 说明正在投屏，此时切后台可能只是去看别的，关掉会打断投屏
- **5 秒延迟**：避开下拉状态栏、系统弹窗这类瞬态失焦
- **窗口不可见才计时**：见下面的坑

**坑：进程 importance 判不出前后台。**
第一版用 `getRunningAppProcesses()` 的 `importance <= IMPORTANCE_VISIBLE` 判断，结果按 HOME 之后
`importance` 一直停在 **125**（`IMPORTANCE_FOREGROUND_SERVICE`）—— CarLife 的 `LinkService`
是前台服务，把整个进程吊在这个档位，永远不会掉到后台档，于是"永远在前台"，一次都没触发。

改用窗口可见性：

```java
View dv = a.getWindow().getDecorView();
return dv.isShown() && dv.getWindowVisibility() == View.VISIBLE;
```

Activity 走 onStop 后 `windowVisibility` 变 GONE、`isShown()` 为 false，判得准。

实测（按 HOME 后 9 秒）：

```
I CarLifeBoot: background detected, arming timer
I CarLifeBoot: taken over by another link, disconnecting
pid: []      服务数: 0
```

## 35. 高级功能 →「设为桌面」

**必须先有 HOME 入口，代码才调得起来。** manifest 里加了一个 alias：

```xml
<activity-alias android:name="com.mukele.carlife.HomeAlias"
    android:targetActivity="com.baidu.carlifevehicle.CarlifeActivity" android:exported="true">
  <intent-filter>
    <action android:name="android.intent.action.MAIN"/>
    <category android:name="android.intent.category.HOME"/>
    <category android:name="android.intent.category.DEFAULT"/>
  </intent-filter>
</activity-alias>
```

用 alias 而不是给 `CarlifeActivity` 直接加，是为了不动原来的 LAUNCHER 入口与 USB alias。

**启动行为页第 4 张卡「设为桌面」**（`rowBootHome` / `tvBootHome`）：
- 点击 → `Intent(ACTION_MAIN).addCategory(CATEGORY_HOME)` 弹系统的"选择主屏幕应用"
- 弹不出来（部分车机裁掉该选择器）→ 退到 `Settings.ACTION_HOME_SETTINGS`
- 当前状态用 `resolveActivity(..., MATCH_DEFAULT_ONLY)` 反查：已是桌面显示「已是桌面」(lime)，
  否则「去设置 ›」

**验证**：

```
$ cmd package query-activities -c android.intent.category.HOME -a android.intent.action.MAIN
4 个候选：cn.aomcarfiled / com.android.launcher3 / com.android.settings / com.baidu.carlifevehicle.mod
```

点卡片后系统弹「将"傲哈桌面-CarFileD"设为主屏幕应用 / 仅此一次 / 始终」，候选列表里能看到
CarLife（黑灰新图标）。**没有替用户点"始终"** —— 改默认桌面属于系统级变更，留给用户自己决定。

## 36. 弹窗带出系统栏 + 启动行为卡去掉装饰图标

**弹窗顶部冒出系统状态栏**：`Dialog` 是独立 window，**不继承宿主 Activity 的 SYSTEM_UI_FLAG**。
CarLife 主界面本身是全屏的，所以平时看不到状态栏；一旦弹 Dialog，状态栏/导航栏就被带出来压在界面顶部
（点「默认启动卡片」时那条时间电量就是这么来的）。

7 处 Dialog 全都没有做全屏处理，统一收进 `BoxUi.fullscreen(Dialog)`：

```java
w.setFlags(FLAG_FULLSCREEN, FLAG_FULLSCREEN);
w.getDecorView().setSystemUiVisibility(LAYOUT_STABLE | LAYOUT_FULLSCREEN | LAYOUT_HIDE_NAVIGATION
        | FULLSCREEN | HIDE_NAVIGATION | IMMERSIVE_STICKY);
```

调用点：BoxBoot / BoxDesktop / BoxPicker / BoxRename / BoxWallpaperPicker / DesktopSetup×2。

**去掉启动行为四卡的彩色方块图标**（ON/APP/MEM/HOME）：窄卡里 36dp 方块占了大半宽度，
只是装饰没有信息量。改成纯文字卡（标题 / 说明 / 底部值），卡高 182→150dp。

**顺带修的折行**：值从 15sp 降到 13sp 并加 `singleLine` —— 第一版去掉图标后
`CarLife 车机端 ›` 在 116dp 宽的卡里折成两行，把第二张卡撑得比其他三张满。

## 37. 删二级图标 → 设置页打不开（ViewBinding 回归）

**现象**：把二级设置行左侧的彩色方块整块删掉后，点设置直接失败：

```
E CarlifeActivity: [SETTINGS] show failed
E CarlifeActivity: java.lang.NullPointerException: Missing required view with ID: ...id/icDecoderAuto
    at w5.h(SourceFile:29)
```

设置页完全打不开 —— 比原来的"图标多余"严重得多。

**根因**：CarLife 用 **ViewBinding**（混淆后是 `w5`）。布局里**每一个带 `android:id` 的 view 都是 required**，
绑定类在 inflate 后逐个 `requireViewById`，缺一个就抛 `Missing required view with ID`。
那 46 个图标块的内部是 `<ImageView android:id="@id/icRowXxx">`，删块 = 删 id。

**正确做法**：块要留在树里，只是让它不占位。把 45 个二级图标块原样收进一个
`0×0 + visibility="gone"` 的容器，塞在根布局末尾：

```xml
<LinearLayout android:visibility="gone" android:layout_width="0.0dip" android:layout_height="0.0dip">
    <!-- 45 个 <FrameLayout bg_ric_*> + <ImageView android:id="@id/icRowXxx"> 原样 -->
</LinearLayout>
```

视觉上等同于"没有图标"（父容器 0×0 且 gone），但 id 全在，`w5.h()` 正常绑定。

**验证**：设置页正常打开，`SETTINGS show failed` = 0、`Missing required view` 无、`FATAL EXCEPTION` = 0；
连接 / 画质与性能 / 语音与音频 / 按键 各 tab 都无图标且不崩。

**教训**：改 CarLife 的布局，**不能让任何带 id 的 view 消失**。要"隐藏"而不是"删除"；
真要删除，得同时确认没有 ViewBinding 绑定它。这条同样适用于以后清理任何 "看似装饰" 的 view。

## 38. 首页左上角小时间 + 一个容易白忙的坑

**小时间**：`activity_main` 的 `statusPanel` 里、三套 `home_layout_*` include 之后加
`TextView id=boxClock`（**水平居中、顶部**、34sp monospace、`letterSpacing=0.04`、`includeFontPadding=false`、无底色）。

第一版做的是左上角 13sp 胶囊小字，用户要求「居中大一点」，改成顶部居中 34sp 纯文字 ——
大字本身够醒目，再加 pill 底反而笨重；它和右上协议胶囊一居中一靠右，不打架，也不压卡片区（卡片从 y=135 起）。

后续「优化排版和字体」又调了三处：
- **冒号弱化**：`SpannableString` 给冒号单独上 `#7C848C` —— 跟数字一样粗白的冒号在大字号下很抢眼，
  压暗后读数更利落。**不改字号**：`RelativeSizeSpan` 会让冒号贴基线视觉下沉，比"一样大但变淡"更难对齐。
- `letterSpacing` 0.04 → **0.02**（0.04 在大字上偏散）
- 上边距 8 → **14dip**（原来贴着顶边）
- `fontFeatureSettings="tnum"` 让数字定宽，分钟跳变时不左右抖

字体仍用 `monospace`：它和卡片眉标 `// CARLIFE`、`CRATE / 01` 是同一套工业感，换 sans 会跟这套体系脱节。

**反模式（这轮踩的）**：用「注释锚点 + 另一个方法名」做 `find()` 边界替换，
而那个方法其实在锚点**之前**，结果把整段 `applyBackdrop` + `lastChrome` 复制了一遍，
后面又因为删除区间算错多留了一个 `}`。改了三次才编译通过。
**改 Java 方法体一律用正则匹配完整方法块（或括号配平），不要用两次 find 的区间。**
放在 include 之后是为了三套首页布局（simple/swipe/side）都能看到，且 z 序在最上。

刷新在 `Extras.paintClock()`，跟 ticker 一起跑，**分钟变了才重建字符串**（平时只比文本），
避免每 600ms 造一遍 Calendar/StringBuilder 给 2G 车机添垃圾。

**坑：改了 `base/res/layout/activity_main.xml` 完全没效果。**

`build.sh` 的 `patch_res()` 会用 `scripts/templates/` 和 `scripts/res/` **覆盖** `base/` 里的同名文件：

```bash
cp scripts/templates/home_layout_simple.xml proj/res/layout/home_layout_simple.xml
cp scripts/templates/home_layout_swipe.xml  proj/res/layout/home_layout_swipe.xml
cp scripts/templates/home_layout_side.xml   proj/res/layout/home_layout_side.xml
cp scripts/res/bg_desktop_card.xml          proj/res/drawable/bg_desktop_card.xml
cp scripts/res/bg_dock_panel.xml            proj/res/drawable/bg_dock_panel.xml
cp scripts/templates/activity_main.xml      proj/res/layout/activity_main.xml
cp scripts/assets/terrain_map.jpg           proj/res/drawable-nodpi/terrain_map.jpg
```

所以这几个文件**必须改 `scripts/templates/`（或 `scripts/res/`）里的那份**，改 `base/res/` 会被静默覆盖，
构建成功、装机成功、就是界面上看不到 —— 我第一次就是这么白跑了一轮，还去查 APK 和 uiautomator。
`activity_settings.xml` 不在这张名单里，所以改 `base/res/` 是有效的（之前那些改动才是对的）。

**验证**：左上角显示 `15:22`，与右上协议胶囊同一套玻璃底；`FATAL EXCEPTION` = 0。

## 39. 设置左栏收窄 300dp → 196dp

`activity_settings.xml` 的 `@id/sidebar` 原来 300dp，在 1280 宽屏上占 470px（约 37%），
右侧内容区被挤到 788px，几个三选一控件（无线/有线/直连、滑动/左侧/简约、退出应用/返回车机首页/…）
只能挤在同一行末尾。

改成 **196dp**（312px）：

- 左栏四个分组标题（全局设置 / 高级功能 / CarLife 设置 / 关于）16sp 仍然单行放得下
  （最长是「CarLife 设置」5 字 ≈ 200px，加左右 padding 20dp 后仍在 327px 内）
- 内容区从 788px 增到 946px，行内控件排布明显宽松

两套布局（`layout/` 与 `layout-v21/`）都改，API≥21 只读 v21 那份。

## 40. 对照 CarLife 3.6（哈弗H6 版）→ 移植 USB 授权自动点击

拿到一份 `CarLife3.6_哈弗H6.apk`（包名 `com.baidu.carlifevehicle`，未混淆），解包对比后找到"有线握手慢"的关键差别。

### 3.6 的互联实现

| 层 | 实现 |
|---|---|
| USB 检测 | `device_filter.xml` 只有 `<usb-device />` —— 空 filter，**匹配所有 USB 设备** |
| AOA | `AOAHostSetup` + `AOAConnectManager`（Connect/Read/SocketRead 三线程）|
| 协议版本 | 0x2454=9300 / 0x23f2=9202 / 0x2008=8200 |
| **自动授权** | `UsbAccessibilityService`，label「USB设备授权自动点击」|

无障碍配置：`typeWindowStateChanged` + `notificationTimeout=1500` + `canRetrieveWindowContent=true`。
代码取 `getRootInActiveWindow()` → 找 Button → 文字匹配「确定」/「允许」→ `performAction(ACTION_CLICK)`。

### 我们的 3.2.340 缺什么

- `device_filter` 是 **18 个具体 vendor-id 白名单**（手机不在列表里连 attach 都不触发）
- **没有自动授权** → 每次插线系统弹「允许访问 USB 设备」，要人工去点
- AOA 主体等价（`c0.smali`，混淆），控制传输超时 2000ms × 3

**所以"握手慢"的主因不是 AOA 重枚举（那 1–3 秒是协议固有），而是那道人工确认关卡。**

### 移植（按用户选择：只做自动授权，保留现有 vendor-id 白名单）

新增 `com.mukele.carlife.UsbAccessibilityService` + `res/xml/accessibility_service_config.xml`
+ manifest 声明（`BIND_ACCESSIBILITY_SERVICE`）。

代码上比 3.6 多做两处防守：
- **只处理 `com.android.systemui` 的窗口** —— 别的 app 的"允许"绝不能碰
- **向上最多找 4 层 clickable 祖先** —— 弹窗里文字节点自己不可点，clickable 在父容器上
- 1.2s 内不重复点，避免同一弹窗连续触发

**build.sh 的坑**：smali 复制是白名单制（`Extras*` / `BoxWallpaperPicker*` / `BoardBackdrop*` / `CornerCut*` / `box/*`），
新类在 `com/mukele/carlife/` 根下，不加白名单就不会进包（dex 里查不到），但构建照样"成功"。
**只加精确文件名，不要用 `carlife/*.smali` 通配** —— probe 是从 base.apk 生成的，通配会把基类自己的
`CarlifeApp.smali` 等原样覆盖回来。

### 开启方式

开发/验证（adb）：

```bash
adb shell settings put secure enabled_accessibility_services \
  com.baidu.carlifevehicle.mod/com.mukele.carlife.UsbAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

量产车机（用户手动，一次性）：设置 → 无障碍 → 打开「USB 设备授权自动点击」。
Android 不允许应用自行开启无障碍服务，这一步必须人工。

**验证**：`dumpsys accessibility` 里已出现
`Service[label=USB 设备授权自动点击, ..., eventTypes=TYPE_WINDOW_STATE_CHANGED, notificationTimeout=1500]`。
真实的"插线自动点掉授权框"要在有手机的车上验。

## 41. 移除 USB 自动授权（无障碍方案放弃）

用了一轮后决定不做：这套东西必须让用户手动开无障碍服务，对车机来说门槛太高，收益抵不上打扰。
整条链路全部拆掉：

| 位置 | 处理 |
|---|---|
| `rowAcc` 设置行（两套布局） | 删除 |
| `BoxBoot` 的绑定 / 状态刷新 | 删除 |
| `AccGuard.java` / `UsbAccessibilityService.java` | 删文件 |
| manifest 里的无障碍 service 声明 | 删除 |
| `res/xml/accessibility_service_config.xml` | 删文件 |
| `strings.xml` 的 `usb_auto_click_desc` | 删除 |
| `build.sh` 白名单两行 | 删除 |
| `scripts/verify.py` 的两条 dex 断言 | 删除 |

**注意**：只删代码不删 verify 断言的话，构建会停在 `RESULT: HAS FAILURES`（断言要求 dex 里必须有这两个类）。

## 42. 包名定为原版 `com.baidu.carlifevehicle`（用户确认）

`scripts/manifest.py` 的 `TARGET_PKG` 是原版包名，理由：直接承接车机原厂系统桌面、方控按键、互联白名单入口。

由此带来两个必须知道的事实：

1. **会覆盖原版 CarLife**，两者不能共存（签名相同则覆盖安装）。
2. 换成这个包名后的首次运行会重新弹权限（如录音），因为对系统来说是新包。

设备清理：卸载了旧的 `.mod` 包（756），只保留原版名的 `merge760`。
`dist/` 同理只留 760，`.mod` 名的旧包进 `archive/apk-history/`。
