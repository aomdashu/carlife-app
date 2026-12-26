# 装机验证清单（本机无设备，以下全部待执行）

> 本轮只做到"构建通过 + 静态自检全 PASS"。UI 手感、启动链路、互斥停止都需要真机确认。
> 建议按顺序做，前一步不过就别往后走——后面每一条都依赖前面。

## 0. 准备

```bash
adb devices                       # 确认车机/模拟器在线
adb install -r dist/CarLife-3.2.340-merge1.apk
adb shell dumpsys package com.baidu.carlifevehicle | grep -E 'versionName|versionCode'
# 期望：versionName=3.2.340-merge1  versionCode=670
adb shell am start -n com.baidu.carlifevehicle/com.baidu.carlifevehicle.CarlifeActivity
```

覆盖安装后应保留：连接方式、分辨率、以及旧的 `desktop_cards` 卡片（会被自动迁移成 `box_cards`）。

## 0.5 已实测（2026-12-24，emulator-5554 / 1280×720@240）

- [x] `install -r` 覆盖 666 → 673 → 674 全部 Success，`firstInstallTime` 未变（**这就是"不用卸载"的证据**）
- [x] 启动 `CarlifeActivity` 正常，`FATAL EXCEPTION` 0
- [x] 待机页竖卡一行渲染正确：连接卡（`// CARLIFE` + WLAN 直连 + 进度）+ `// 01` app 卡 + 「+」等宽同高
- [x] 旧 `desktop_cards` 迁移生效：设备上原有的 Free Auto 卡出现在新卡片区，状态 `○ 就绪`、版本 `1.52 (184)`
- [x] 截图 `shots/home_merge674.png`

## 1. 首页不崩（最重要）

```bash
adb logcat -c && adb shell am force-stop com.baidu.carlifevehicle
adb shell am start -n com.baidu.carlifevehicle/com.baidu.carlifevehicle.CarlifeActivity
sleep 3 && adb logcat -d | grep -E 'FATAL|AndroidRuntime' | head
```
- [ ] 无 `FATAL EXCEPTION`
- [ ] 待机页左侧连接卡正常（图标/标题/提示/进度条与原版一致）
- [ ] 右侧出现卡片区（至少一个虚线「+」）

## 2. 添加卡片

- [ ] 点「+」→ 弹出添加面板，列表带图标、名称、包名
- [ ] 面板宽度不超出屏幕，软键盘默认不弹出
- [ ] 输入关键字后列表过滤正确（名称与包名都能命中）
- [ ] 点一行 → 面板关闭，待机页立刻出现该卡片，角标为 `01`（或对应序号）
- [ ] 再点「+」→ 刚才添加的应用不在列表里（已添加会被排除）

## 3. 启动卡片

```bash
# 点一张卡片后确认前台 Activity 变了
adb shell dumpsys activity activities | grep -m1 mResumedActivity
```
- [ ] 目标应用被拉到前台
- [ ] Toast 显示「已启动 <应用名>」（若停了别的卡，会附「· 已停止 …」）
- [ ] 目标应用未安装时点卡片 → Toast「未安装 · 长按可移除卡片」，不崩

## 4. 互斥停止

- [ ] 先手动打开两个已加卡片的投屏应用
- [ ] 再点其中一张卡片 → Toast 里出现「已停止 X」
- [ ] `adb shell pidof <另一个包名>` 返回空
- [ ] 非 root 车机上若系统拒绝，Toast 显示「无权限停止其他应用」，启动仍成功

## 5. 长按菜单 / 排序 / 移除

- [ ] 长按卡片 → 菜单出现：左移 / 右移 / 移除 / 管理全部卡片 / 取消
- [ ] 「左移」「右移」后卡片位置与角标同步变化
- [ ] 已在最前/最后时点移动 → Toast「已经在最前面 / 最后面」
- [ ] 「移除」后卡片消失，重启应用不再出现

## 6. 管理页

- [ ] 长按「+」→ 打开「卡片管理」全屏页
- [ ] 顶部显示「已配置 N / 12 张」
- [ ] ↑↓ 逐行调整顺序，返回待机页顺序已同步（1 秒内自动刷新）
- [ ] 「＋ 添加应用」→ 与管理页共用的添加面板可用，添加后列表即时刷新
- [ ] 移除后列表即时刷新；清空后显示空状态文案

## 7. 翻页

加满超过一页（窄屏 2 列 × 2 行 = 每页 3 张卡 + 「+」）：

- [ ] 第 1 页满后出现「‹ 1 / 2 ›」
- [ ] 点「›」「‹」翻页，卡片正确
- [ ] 只有一页时翻页条隐藏

## 8. 持久化与刷新

```bash
adb shell am force-stop com.baidu.carlifevehicle
adb shell am start -n com.baidu.carlifevehicle/com.baidu.carlifevehicle.CarlifeActivity
```
- [ ] 卡片、顺序、数量全部保留
- [ ] 在管理页改完返回待机页 → 1 秒内自动重画（不用重启应用）

## 9. 低版本兼容（minSdk 17）

- [ ] Android 4.2–4.4 上不出现 `NoSuchMethodError`（`setLetterSpacing` / `isAttachedToWindow` 都已做版本判断，需实测确认无遗漏）
- [ ] Android 11+ 上添加面板能列出应用（manifest 已有 `<queries>` 声明 MAIN/LAUNCHER）

## 10. 记录

把每一步的实际结果（截图、logcat 片段、`pidof` 输出）贴回本文件，或另建 `docs/VERIFY-RESULT-<日期>.md`。
未通过的项不要"大概没问题"——按失败处理，写进 README 的已知限制。
