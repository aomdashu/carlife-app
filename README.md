# carlife-app · CarLife 车机端 + 启动盒子卡片（合并工程）
<img width="1319" height="755" alt="e1e111978ebaa4dca44b7f8cd300d97a" src="https://github.com/user-attachments/assets/b0678fd2-aeb6-406f-8098-e22e436e79d9" />

CarLife 3.2.340 车机端为本体，把 `carlink-launcher`（启动盒子）的「第三方应用卡片」整套能力并进来。
一个 APK：待机页左边仍是 CarLife 自己的连接卡（连接状态机一行代码没改），右边是可直接启动第三方应用的卡片区。

- 基线：CarLife **3.2.340**（`base/` 是从 `base/base.apk` 解出的 apktool 工程，versionCode 739）
- 产物：`dist/CarLife-3.2.340-merge*.apk`（包名 `com.baidu.carlifevehicle`，已装机验证）
- 签名：`carlauncher.keystore`（与设备上现有 `.mod` 版本同签名，可 `adb install -r` 覆盖升级）

## 目录

```
base/                 apktool 解包基线 + base.apk（probe 壳，只读）
build.sh              构建入口：基线 → 布局/清单 → Java → smali 注入 → 打包签名 → 自检
scripts/
  manifest.py         包名 / 版本 / 注册卡片管理页
  verify.py           产物自检（zipfile + aapt2，不依赖 androguard）
  templates/home_layout_simple.xml   待机页布局（连接卡 + 卡片网格 + 翻页条）
  res/bg_desktop_card.xml            卡片底（#1F2326 + 1px #323A3F）
java/src/
  com/mukele/carlife/box/            盒子卡片模块（本次合并的主体）
    BoxCard.java        卡片模型（pkg / activity / enabled）
    BoxStore.java       顺序与持久化（复用 carlife_settings，迁移旧 desktop_cards）
    BoxIcons.java       图标 96px 缓存、名称、LAUNCHER 入口、可添加列表
    BoxLaunch.java      启动 + 互斥停止 + 启动日志
    BoxUi.java          色板与控件工厂（endfield dark token）
    BoxDesktop.java     待机页卡片网格：渲染 / 分页 / 长按菜单 / 「+」
    BoxPicker.java      添加面板：搜索 + 图标行
    BoxManageActivity.java  卡片管理页：排序 / 移除 / 添加
  Extras.java 等                     基线里原有的辅助类（保持不动）
archive/
  legacy-mod31-scripts/             旧 carlife 工程的 mod31 脚本（不同基线、不同视觉，不参与构建）
  carlife-legacy-*.tgz              已删除的旧 carlife 工程的完整归档
dist/                 构建产物
```

## 这一版做了什么

**合并进来的盒子能力**（原 `carlink-launcher`）：

| 能力 | 在 CarLife 里的落点 |
|---|---|
| 添加第三方应用卡片 | **长按卡片 →「添加卡片」**（不再有「+」占位卡）；卡片区空白处长按同样打开添加面板 |
| 卡片设计 | 复刻 carlink：`// 01` → 76dp 大图标 → 分隔线 → `CRATE / 01` → `01 / DEFAULT`（或 `02 / LINK`）→ 22sp 大名称 → `应用真名 / 包名末段` → `○ 就绪` → 12sp 版本号 |
| 应用图标 | 桌面图标由 CarLife 原蓝色 `#0B8CE8` 改为黑灰 `#33383D`，白 C 与圆角透明保持原样（四个密度各改一份 PNG） |
| 首页时间 | 待机页顶部居中大时间（34sp monospace、冒号弱化、tnum 定宽），每分钟更新；改 `activity_main` 必须改 `scripts/templates/` 那份，`base/res/` 会被构建覆盖 |
| 设置图标 | 二级设置行不再显示彩色方块图标（块本身保留在 0×0 gone 容器里 —— CarLife 用 ViewBinding，删块会让设置页直接崩） |
| 设为桌面 | 高级功能 →「启动行为」第四张卡：调系统主屏幕选择器（manifest 里由 HomeAlias 提供 CATEGORY_HOME 入口），已是桌面时显示「已是桌面」 |
| 启动行为 | 高级功能 →「启动行为」：开机自动打开默认卡片的 App；默认卡片不是本应用且非默认桌面时，支持「互联接管即退」：被其他互联方式挤到后台 1 分钟后自动断开并退出（投屏中、卡片管理页、跳转系统设置期间不触发）；候选卡片含「CarLife 车机端」本机。同页提供「卡片管理」入口 |
| 本地壁纸 | 显示与壁纸页新增「从车机选图」：自建 ListView 文件浏览器（异步缩略图缓存 + 运行时存储权限请求），选中即设为首页背景；「用内置地形图」一键恢复 |
| 设置页导航 | **两级**：左栏四个大分组，右侧顶部横排该组小功能 tab —— 全局设置（显示与壁纸，含「首页布局」）/ 高级功能（启动行为·悬浮球·日志）/ CarLife 设置（画质与性能·连接·语音与音频·按键）/ 关于（应用信息）；页面内不再重复大标题 |
| 长按编辑面板 | 470dp 宽、每行 44dp 的列表：`01 重命名 / 02 添加卡片 / 03 左移一位 / 04 右移一位 / 05 隐藏·显示 / 06 移除`，底部「管理全部卡片 + 取消」；内容超屏时内部可滚动 |
| 连接方式切换 | **点选，不滑动**：滑动模式底部换成「无线 / 有线 / 直连」，横滑手势被吃掉，非当前页直接隐藏（不再露出下一页的半截标题） |
| 卡片排布 | 三套模式统一为**大卡横排 + 自适应填充**：卡片按本页实际张数均分可用宽度 —— 简约 3 张卡时 164dp、2 张时 239dp；滑动 2 张 156dp、1 张 200dp（高度同步放大）；翻页 `‹ 1 / 2 ›` |
| **卡片重命名** | 长按卡片 →「重命名」；管理页点卡片名或「改名」。车机无软键盘，所以提供 12 个点选常用名（投屏/盒子/导航/音乐/视频/电话/设置/文件/浏览/地图/语音/相机），输入框保留给有键盘的设备；留空 = 回系统名 |
| **隐藏 / 显示** | 管理页每行「隐藏」，只是不在首页出现，配置与顺序都留着 |
| 卡片直启 | 点卡片 → 显式 Activity 优先，失败回退 `getLaunchIntentForPackage` |
| 互斥启动 | 启动一张卡前 `am force-stop` 其它卡片的应用（投屏端抢 USB/音频通道） |
| 顺序管理 | 长按卡片「左移 / 右移」；管理页 ↑↓ 逐格移动 |
| 移除卡片 | 长按卡片「移除」；管理页每行「移除」（红色只给删除） |
| 管理页一行的操作 | 「改名 / 隐藏 / ↑ / ↓ / 移除」五个按钮共 204dp，行宽 773dp，一行放得下 |
| 卡片上限 | 12 张（2G 车机内存与网格容量） |
| 持久化 | `carlife_settings` → `box_cards`（JSON），首次读取自动迁移旧 `desktop_cards` |
| 启动记录 | `files/box_launch.log`，超 64KB 轮转，保留最近 3 份 |

**首页三种模式（设置 → 连接 → 首页布局：滑动 / 左侧 / 简约）都有卡片**：

| 模式 | 版式 | 卡片形态 |
|---|---|---|
| 简约 | 连接卡 ＋ app 卡 ＋「+」同宽同高一行，底部一行「无线 / 有线 / 直连」 | 竖卡 157×248dp（`// 序号` 眉标 → 图标 → 名称 → 包名 → 细线 → 状态 → 版本） |
| 滑动 | 三页连接视图（无线/有线/直连）在左，`swipeRow` 加 `paddingEnd=186dp` 让位 | 右侧一列紧凑卡 170×96dp（图标 40 ＋ 名称/状态），一页 2 张 + 「+」 |
| 左侧 | 左栏 224dp 导航 ＋ 主内容 ＋ 右列卡片 | 同上紧凑卡，一页 3 张 + 「+」 |

- 同一份数据渲染到三个宿主（`desktopAppGrid` / `…Swipe` / `…Side`），切换布局不用重画、也不会"切过去空白"
- 简约模式的卡片宽高运行时算：`slots = (屏宽dp - 24 + gap) / (140 + gap)`，钳 3~6 格；连接卡由 `sizeConnCard()` 强制同宽同高
- 三套布局各自的翻页条（`desktopAppPager{Swipe,Side}`），只有一页时自动收起
- 简约首页底部的连接方式切换（`BoxModeSwitch`）不复制切换逻辑：点击时对 CarLife 自己的
  `sideNavWifi / sideNavCable / sideNavP2p` 调 `performClick()`，状态机、写盘、重建 UI 全由 app 完成；
  当前项高亮由 1 秒轮询 `carlife_settings.connection_mode` 跟随

**顶栏：三键合成右上竖胶囊**（原来是横排在左上，和顶栏票签抢位置）：

- 位置 `end|center_vertical`，`marginEnd=14dp`；三格 48dp、格间 1dp rule、容器 `#1F2326` + 1px `#323A3F`
- 直角不是圆角：endfield 的规矩是 radius 一律 0，整体块靠底色与边线读成"胶囊"
- 图标 22dp（原 28dp），`Extras.tintIcons(actionDock, #E8EEF4)` 把三个图标刷成亮色

**提示与状态上色（都在运行时做，资源改不动）**：

| 位置 | 做法 |
|---|---|
| 操作反馈 | `BoxToast`：decorView 底部的自绘条（`#1F2326` + 1px `#323A3F` + ink 字），替换系统 Toast（浅色圆角胶囊）；2 秒自收，全局复用同一个 View |
| 滑动页指示点 | `Extras.paintSwipeDots()`：按 `connection_mode` 给 `swipeDot0..2` 上色（当前 `#B8FF3D`，其余 `#2A3034`） |
| 左侧导航 | `Extras.paintSideNav()`：当前项 chip 底 + lime 字 + lime 竖条，其余透明 + muted；跟着 600ms chrome ticker 刷，压过 app 自己的设色 |

**设置页也已统一**（`activity_settings.xml` + 6 个 drawable）：

| 项 | 原来 | 现在 |
|---|---|---|
| 底色 | 蓝色壁纸 + 半透明玻璃（`#94101826`） | 地形图压暗 + `#171A1C` / `#1F2326` 中性面板 |
| 圆角 | 18 / 16 / 12 / 10dp | 一律 0（与首页直角语言一致） |
| 文字 | `#fff2f5fa` / `#ff8e98a8`(73 处) | `#EDEDED` / `#A3A3A3` |
| 强调 | 蓝 `#3f8cff` / 紫 `#8b83f0` | lime `#B8FF3D` |
| 栏目图标 | 渐变圆角方块 | 实色直角方块（保留蓝/紫/绿/橙/灰做辨识） |
| 状态胶囊 | 蓝底圆角 | chip 底 + 1px RULE 直角 |
| 左栏当前项 | 只有首屏「连接」是绿的 | 每个栏目选中都 lime 字 + chip 底 |

**皮肤用 endfield dark（不是 carlink 的纸面，也不是 CarLife 的深蓝）**：

| 角色 | 值 | 用在哪 |
|---|---|---|
| ground | `#171A1C` | 待机地面（等高线纹理打底）、管理页整页底 |
| panel | `#1F2326` | 卡片、弹窗、列表行 |
| rule | `#323A3F` | 1px 分隔线、卡片边 |
| ink | `#EDEDED` | 主文字、图标 |
| ink2 | `#A3A3A3` | 次要文字、序号、版本 |
| signal | `#B8FF3D` | 只给"当前/生效"：运行中的卡、进度条、主操作 |

地面不是纯色：`res/drawable-nodpi/terrain_map.jpg`（1600×720，按 endfield token 离线生成：`#171A1C` + 9%~18% 等高线 + 22% 45° 斜线带），
由 `Extras.installBackdrop()` 挂到 `statusPanel`，`BoardBackdrop` 按 `connection_mode` 左右平移 −160 / 0 / +160（图比屏宽多 320px，不会露边）。
这张图**不能被密度缩放**（nodpi），否则 1280 宽的屏上等高线会糊成噪点。
- 顶部标题条：carlink 的「// INTERCONNECTION / 车机盒子 / 设置 / 关闭」在 CarLife 里会与它自己的
  左上三键（电源/首页/齿轮）和右上协议票签抢位置，所以不加重复标题，只在卡片行下方留一行 `//` 提示

**保留 CarLife 作为主导框架的部分**：

- 首页结构不动：`activity_main` → `statusPanel` → `include home_layout_simple/swipe/side`，卡片区只占右侧空容器
- 连接卡内所有控件 id 原样保留（`simpleIcon` / `simpleTitle` / `simpleHint` / `simpleBarFill` / `simpleCancel` …），连接状态机、进度动画仍由 CarLife 自己驱动
- 色板 endfield dark：`#1F2326` 卡面 / `#323A3F` 细边 / `#EDEDED` ink / `#A3A3A3` ink2 / `#B8FF3D` signal / `#171A1C` 地面
- 一页卡数 = 格数 − 2（连接卡与「+」各占一格）：窄屏 4 格 = 2 张 app 卡，宽屏 6 格 = 4 张，超出用「‹ 1 / 2 ›」翻页

## 版本与覆盖更新（不用卸载）

能不能 `install -r` 覆盖，只取决于两件事：**签名与设备上那个包一致**、**versionCode 不小于它**。
这两条现在是工程保障，不靠记性：

1. **versionCode 单一来源**：`version.txt` 存"下一个可用的号"，`build.sh` 成功后自动 +1（失败不占号）。
   连续出包不会出现"忘了改号 → 系统拒绝降级 → 只能卸载"。
   ```bash
   bash build.sh            # 自动取号，产物名带号：CarLife-3.2.340-merge739.apk
   bash build.sh hotfix 800 # 也可以显式指定后缀与号
   ```
2. **签名固定在项目内，且等于设备上现在那个包的证书**：
   `keystore/debug.keystore`（口令 `android`，别名 `androiddebugkey`，证书 `CN=Android Debug`）。
   这台设备上历史遗留的是 `3.2.340-box1`，正是这把证书签的 —— 所以默认必须用它，否则每次都要卸载。
   `build.sh` 对证书指纹做断言（期望 `1c3640a69d9ad9adc045b2fefd831910a1e2a5655de23eeec2386c8796f9d183`），
   指纹变了直接失败：换证书意味着"设备上必须先卸载"，这问题要在构建时拦住，而不是留到安装现场。
   备选的 `keystore/carlauncher.keystore`（`CN=Haval Car Launcher`，`8a3caa76…`）仍保留，
   换成它构建时需同时改 `KS/KSPASS/KSALIAS/EXPECT_CERT`，并接受一次卸载。
3. **安装脚本**：`bash install.sh` 自动找 adb、打印设备上现有版本、覆盖安装，
   并按失败码给出处置（签名冲突 / 降级 / 空间不足），不再丢一段 `INSTALL_FAILED_*` 让人猜。
   ```bash
   bash install.sh                 # 覆盖更新 dist 里最新的包
   bash install.sh --start         # 装完拉起 CarlifeActivity
   bash install.sh --uninstall     # 显式卸载（会清连接设置与卡片）
   ```

**这台设备已经验证过不用再卸载**（2026-12-24，`emulator-5554` / 1280×720）：

```
安装前 versionCode=666 versionName=3.2.340-box1   firstInstallTime=21:55:48
install -r hotfix(673)  → Success
install -r merge674     → Success   versionName=3.2.340-merge674
安装后 firstInstallTime 仍是 21:55:48（数据没被清），lastUpdateTime=22:44
```

**什么时候仍需要卸载一次**：设备上那个包是**第三把证书**签的，或者你主动换了 keystore（指纹变化）。
Android 的签名校验绕不过去；卸载会清掉 CarLife 自身的连接设置与卡片配置，
有 root 的话先备份 `/data/data/com.baidu.carlifevehicle/shared_prefs/carlife_settings.xml`。

判断设备上那个包是不是同一证书：

```bash
adb shell dumpsys package com.baidu.carlifevehicle | grep -E 'versionName|signatures'
```

**比对版本别看 apk 的 sha256**：apktool 会把当前时间写进 zip 条目，同一个代码库打两次包 sha 也不同。
`scripts/verify.py` 会打印内容指纹，判断"是不是同一份代码"看它：

```
FINGERPRINT dex=7b3f5aff61bac022 layout=e730c7c518a66df2
```

## 目标分辨率对照（1280×720 / density 240 ⇒ 853×480dp）

| 元素 | dp | 1280×720 上的像素 |
|---|---|---|
| 屏幕 | 853×480 | 1280×720 |
| 连接卡 / 竖卡 | 157×248 | 236×372 |
| 卡片间距 | 10 | 15 |
| 底部切换器（三格） | 253×33 | 380×50 |
| 右上胶囊 | 48×152 | 72×228 |
| 顶栏留白（卡片行上沿） | ≈90 | ≈135 |

所有尺寸都在 `BoxDesktop` / 布局里以 dp 声明、按 `density` 换算，换分辨率不会"看起来对但量出来错"。
卡片宽高由 `cardWidth()/cardHeight()` 现算（钳 140~240dp、180~248dp），不写死。

## 构建

```bash
bash build.sh                 # 自动取号（version.txt），后缀 merge<号>
bash build.sh hotfix 800      # 指定后缀与 versionCode（成功后 version.txt 变 801）
```

工具路径用环境变量覆盖（默认值指向本机 build_env）：

```bash
JH=.../jdk-17.0.2 BT=.../build-tools/33.0.2 AJ=.../platforms/android-33/android.jar \
APKTOOL=.../apktool.jar KS=.../carlauncher.keystore KSPASS=carlauncher bash build.sh
```

构建过程（fail-fast，任何一步失败都不会产出"看起来成功"的包）：

1. `base/` → `proj/`（`proj/` 是产物目录，改它会被下一次构建覆盖）
2. `manifest.py`：包名 → `com.baidu.carlifevehicle`、版本、注册 `BoxManageActivity`
3. 布局与 drawable 覆盖
4. `javac` → `d8` → 用 `base.apk` 做壳反成 smali → 只搬 `Extras*` / `BoardBackdrop*` / `CornerCut*` 与整个 `com/mukele/carlife/box/`
5. `CarlifeActivity.onCreate` 末尾注入 `BoxDesktop.attach(this)`（`invoke-static/range`：`.locals 26` 下 p0 是 v26，35c 编码不支持）
6. apktool 打包（在 `C:/cl_merge` 这类纯 ASCII 路径下做，aapt 遇中文路径会 `failed to open directory`）→ zipalign → apksigner
7. `verify.py` 自检 + 复制到 `dist/`

## 验证状态

**静态自检（`python scripts/verify.py signed.apk`）全部 PASS**：

```
package = com.baidu.carlifevehicle
versionName = 3.2.340-merge1 / versionCode = 670
launchable-activity = com.baidu.carlifevehicle.CarlifeActivity
classes.dex 含 BoxCard/BoxStore/BoxIcons/BoxLaunch/BoxUi/BoxDesktop/BoxPicker/BoxManageActivity
resources.arsc 含 desktopAppGrid/Col/Pager/Prev/Page/Next/Tip 七个新 id
CarlifeActivity 类未被 stub 覆盖
apksigner verify 通过
```

**已装机验证**（`emulator-5554`，1280×720 @240dpi ⇒ 853×480dp）：

| 项 | 结果 |
|---|---|
| 覆盖安装（666 → 673 → 674） | `Success`，`firstInstallTime` 未变 |
| 启动 `CarlifeActivity` | 正常，`FATAL EXCEPTION` 计数 0 |
| 待机页竖卡 | 连接卡 + `// 01` app 卡 + 「+」同宽同高一行，见 `shots/home_merge674.png` |
| 旧卡片迁移 | 设备上一张 `desktop_cards`（Free Auto）自动出现在新卡片区，状态 `○ 就绪` |
| 卡片宽高 | 853dp 宽 ⇒ 5 格、每卡 157×248dp（截图实测 236×372px） |
| endfield 地面 | 背景像素 `(22,26,29)` = `#161A1D`，卡面 `(31,35,38)` = `#1F2326`（`shots/home_endfield_676.png`） |
| 右胶囊 | 72×228px（48×152dp），`marginEnd` 21px，垂直居中 y≈244–475（`shots/v683_dock.png`）；点齿轮打开设置（`v683_settings_from_dock.png`） |
| 设置页版本 | 底部显示 `3.2.340 (684)`，与包版本一致（原来写死 `(657)`，构建时按 versionCode 注入） |
| 卡片改名 | 点「投屏」预设 → 保存，卡片名从 `Free Auto` 变「投屏」（`shots/v686_renamed.png`） |
| 隐藏 / 显示 | 隐藏后首页只剩 carbox；管理页该行标注 `01 · 已隐藏`，按钮变「显示」（`v687_manage3.png`、`v687_restored2.png`） |
| 卡片图标 | 保留应用原色（`Extras.tintIcons` 已按子树跳过；之前被 SRC_IN 染成白方块） |
| 首页切换 | 点「有线」→ 连接卡整体变 USB AOA；点「直连」→ 变 WLAN 直连；切换器高亮同步（`shots/v681_mode_cable.png`、`v682_p2p.png`） |
| 提示条 | 添加卡片后底部显示「已添加 carbox」（自绘，非系统 Toast）：`shots/v689_added_toast.png` |
| 指示点 / 导航 | 滑动模式第三点为 lime；左侧模式「03 WLAN 直连」lime 字 + 竖条 + 深底：`shots/v690_swipe2.png`、`v690_swipe.png` |
| 三种模式 | 简约 / 滑动 / 左侧 各截一张：`shots/v679_1_swipe.png`、`v679_2_side.png`、`v679_3_simple.png`（机身实拍，非模拟图） |

**未验证**：点卡片拉起第三方应用、长按菜单/添加面板/管理页的触摸路径、翻页（需要先加满一页）、
「滑动 / 左侧」两套布局。清单见 `docs/VERIFY-CHECKLIST.md`。

## 已知限制

1. 首页顶栏没有加 carlink 那种标题条（会跟 CarLife 自己的三键/票签打架）；要加需要先决定放在哪一侧
2. 拖动排序未实现（改为左移/右移 + 管理页 ↑↓）：车机触摸拖动误触率太高，收益不值得
3. `am force-stop` 其它包在非 root 车机上会被系统拒（`Security exception`），此时提示"无权限停止其他应用"，启动本身仍然成功
4. 卡片名与图标实时取自 PackageManager，应用改名/换图标会自动跟随；应用卸载后卡片变灰占位，需长按移除
5. 未做卡片分组/文件夹/自定义图标
6. 无线断连后偶发保留最后一帧投屏画面，当前仅在 `Extras.traceLink()` 埋点 `CarLifeLink` 日志取证，待抓取真机断连序列后再定补偿条件

## 与旧工程的关系

- 旧 `work/carlife/`（mod31 纸色重设计 + mod2~mod7 卡片实验）已归档到 `archive/carlife-legacy-*.tgz` 并从工作区删除
- 旧 mod31 脚本（`theme.py` / `drawables.py` / `settings_layout.py` / `smali_patch.py`）是 3.2.329 基线的整套换肤，
  与 3.2.340 基线的 smali 结构不同，已移入 `archive/legacy-mod31-scripts/`，**不参与本工程构建**
