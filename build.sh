#!/usr/bin/env bash
# carlife-app 构建入口：基线 → 布局/清单 → Java(盒子卡片) → smali 注入 → 打包签名 → 自检
#
# 设计要点：
#   1. 基线是可复现的 base/（apktool 解包目录 + 原始 base.apk），构建永远从 base 重新生成 proj/，
#      任何人改了 proj/ 都会被下一次构建覆盖 —— proj/ 是产物，不是源码。
#   2. 盒子卡片模块有自己的包 com.mukele.carlife.box，构建时按目录整体搬进 smali。
#   3. 版本号只有一个来源 version.txt（存"下一个可用 versionCode"），构建成功自动 +1，
#      所以连续出包不会出现"versionCode 没涨 → 系统拒绝降级 → 必须卸载"。
#   4. 签名密钥放进项目 keystore/，并对签名指纹做断言：一旦指纹变了（换 keystore、换机器丢密钥），
#      构建直接失败并提示"这版装到设备上必须卸载"，而不是让问题留到安装时才暴露。
set -e
cd "$(dirname "$0")"
ROOT=$(pwd)

PY=${PY:-python}
JH=${JH:-/c/Users/AOMMASTER/WorkBuddy/2026-10-20-22-26-27/build_env/jdk-17.0.2}
BT=${BT:-/c/Users/AOMMASTER/WorkBuddy/2026-10-20-22-26-27/build_env/android-sdk/build-tools/33.0.2}
AJ=${AJ:-/c/Users/AOMMASTER/WorkBuddy/2026-10-20-22-26-27/build_env/android-sdk/platforms/android-33/android.jar}
APKTOOL=${APKTOOL:-/c/Users/AOMMASTER/.workbuddy/tools/apktool/apktool.jar}
# 签名跟着项目走，且必须是**设备上现在那个包的证书**，否则每次升级都得先卸载。
# 设备上历史遗留的是 3.2.340-box1，签的是 Android Debug（1c3640a6…），所以默认用它：
#   keystore/debug.keystore      口令 android      别名 androiddebugkey   ← 默认
#   keystore/carlauncher.keystore 口令 carlauncher  别名 carlauncher      ← 备选（换了它就要卸载一次）
KS=${KS:-$ROOT/keystore/debug.keystore}
KSPASS=${KSPASS:-android}
KSALIAS=${KSALIAS:-androiddebugkey}
# 证书指纹断言：换证书等于换应用身份，设备上必须卸载一次才能装，这种问题要在构建时就拦住
EXPECT_CERT=${EXPECT_CERT:-1c3640a69d9ad9adc045b2fefd831910a1e2a5655de23eeec2386c8796f9d183}

SUFFIX=${1:-merge}
VERSION_FILE=$ROOT/version.txt
if [ -n "$2" ]; then
  VCODE=$2
else
  VCODE=$(tr -dc '0-9' < "$VERSION_FILE" 2>/dev/null || true)
  [ -n "$VCODE" ] || VCODE=672
fi
# 缺省后缀带上 versionCode，产物名与设备里装的那一版一眼能对上。
# 注意别写成 `[ ... ] && SUFFIX=...`：条件为假时整条语句返回 1，set -e 会当场退出（踩过）
if [ "$SUFFIX" = "merge" ]; then
  SUFFIX="merge$VCODE"
fi

# aapt 在含中文路径下会 failed to open directory，打包必须在纯 ASCII 目录进行
ASCII=${ASCII:-/c/cl_merge}
LOG=build/build.log

mkdir -p build dist

mk_proj() {
  echo "== 1/6 基线 -> proj"
  rm -rf proj
  cp -r base proj
  # base.apk 只是重新生成 probe.apk 用的壳，放进 proj 会被 apktool 当未知文件打进包
  rm -f proj/apktool.yml.bak proj/base.apk
}

patch_res() {
  echo "== 2/6 清单与布局"
  "$PY" scripts/manifest.py proj "$SUFFIX" "$VCODE" || exit 1
  "$PY" scripts/patch_settings_layout.py proj || exit 1
  # 首页三种模式各一份布局，三份都要换：只换 simple 会让"滑动/左侧"变成没有卡片区的旧页
  cp scripts/templates/home_layout_simple.xml proj/res/layout/home_layout_simple.xml
  cp scripts/templates/home_layout_swipe.xml proj/res/layout/home_layout_swipe.xml
  cp scripts/templates/home_layout_side.xml proj/res/layout/home_layout_side.xml
  cp scripts/res/bg_desktop_card.xml proj/res/drawable/bg_desktop_card.xml
  cp scripts/res/bg_dock_panel.xml proj/res/drawable/bg_dock_panel.xml
  # 首页骨架：右上三键合成竖胶囊（原来的横排三键在左上，与票签抢位置）
  cp scripts/templates/activity_main.xml proj/res/layout/activity_main.xml
  # 待机地面：endfield token 的深色等高线（1600x720，比屏宽多 320px 给模式位移用）。
  # nodpi：这张图按像素铺，不能被密度缩放，否则 1280 的屏上会糊成一片。
  mkdir -p proj/res/drawable-nodpi
  cp scripts/assets/terrain_map.jpg proj/res/drawable-nodpi/terrain_map.jpg
  # 重绘的高清抗锯齿启动图标（PNG8 优化，覆盖 mdpi/hdpi/xhdpi/xxhdpi，车机无需 xxxhdpi）
  for d in drawable-mdpi drawable-hdpi drawable-xhdpi drawable-xxhdpi; do
    mkdir -p "proj/res/$d"
    cp "scripts/res/icon/$d/ic_launcher.png" "proj/res/$d/ic_launcher.png"
  done
  "$PY" scripts/slim_apk.py proj || exit 1
}

build_java() {
  echo "== 3/6 Java -> dex -> smali"
  rm -rf java/classes java/dex probe.apk probe_out
  mkdir -p java/classes java/dex
  "$JH/bin/javac" -encoding UTF-8 -source 8 -target 8 -nowarn \
      -bootclasspath "$(cygpath -w "$AJ")" -d java/classes \
      $(find java/src -name '*.java') || exit 1
  ( cd java/classes && "$JH/bin/java" -cp "$(cygpath -w "$BT/lib")\\*" com.android.tools.r8.D8 \
      --min-api 17 --lib "$(cygpath -w "$AJ")" --output ../dex \
      $(find . -name '*.class' | sed 's|^\./||') ) || exit 1
  # 用一个只有 dex 的壳让 apktool 把 dex 反成 smali：资源不参与，-r 跳过 res
  "$PY" - <<'PY' || exit 1
import zipfile
zin = zipfile.ZipFile('base/base.apk')
zout = zipfile.ZipFile('probe.apk', 'w', zipfile.ZIP_STORED)
for it in zin.infolist():
    if it.filename == 'classes.dex' or it.filename.startswith('META-INF/'):
        continue
    zout.writestr(it, zin.read(it.filename))
zout.writestr('classes.dex', open('java/dex/classes.dex', 'rb').read())
zout.close()
print('  probe.apk built')
PY
  "$JH/bin/java" -jar "$APKTOOL" d -r -f probe.apk -o probe_out >/dev/null 2>&1 || exit 1

  # 只搬我们自己的类：默认包下的 Extras/BoxWallpaperPicker/BoardBackdrop + box 包整体
  cp probe_out/smali/Extras*.smali proj/smali/
  cp probe_out/smali/BoxWallpaperPicker*.smali proj/smali/
  cp probe_out/smali/BoardBackdrop*.smali proj/smali/
  mkdir -p proj/smali/com/mukele/carlife/box
  cp probe_out/smali/com/mukele/carlife/box/*.smali proj/smali/com/mukele/carlife/box/
  # 无障碍（USB 授权自动点击）等 carlife 包根下的类
  mkdir -p proj/smali/com/mukele/carlife
  echo "  box classes: $(ls proj/smali/com/mukele/carlife/box/*.smali | wc -l) smali files"
}

inject_hook() {
  echo "== 4/6 onCreate 注入"
  "$PY" - "$VCODE" <<'PY' || exit 1
import io, re, sys
vcode = sys.argv[1]
# 从 CarlifeApp.smali 自动提取 CarLife 内核版本号（当前 3.2.343）
_ca_txt = io.open('proj/smali/com/mukele/carlife/CarlifeApp.smali', encoding='utf-8').read()
_mk = re.search(r'versionName=(3\.2\.\d+)', _ca_txt)
kernel_ver = _mk.group(1) if _mk else '3.2.343'
# 设置页底部版本号：3.3（<内核版本>）
pw = 'proj/smali/w5.smali'
tw = io.open(pw, encoding='utf-8').read()
tw2 = re.sub(r'3\.2\.34\d \(\d+\)', '3.3\uff08%s\uff09' % kernel_ver, tw)
if tw2 != tw:
    print('  settings version -> 3.3（%s）' % kernel_ver)
    tw = tw2
# 启动日志 banner 同步为 3.3
pa = 'proj/smali/com/mukele/carlife/CarlifeApp.smali'
ta = io.open(pa, encoding='utf-8').read()
ta2 = re.sub(r'versionName=3\.2\.34\d versionCode=\d+', 'versionName=3.3 versionCode=%s' % vcode, ta)
if ta2 != ta:
    io.open(pa, 'w', encoding='utf-8', newline='\n').write(ta2)
    print('  CarlifeApp banner -> 3.3 (%s)' % vcode)
# 关于页第二个复制按钮：个人 QQ -> carlife 桌面群 1138931481
py3 = 'proj/smali/y3.smali'
ty3 = io.open(py3, encoding='utf-8').read()
if '"358775141"' in ty3:
    io.open(py3, 'w', encoding='utf-8', newline='\n').write(ty3.replace('"358775141"', '"1138931481"', 1))
    print('  y3.smali copy QQ -> 1138931481')
# 默认连接方式改为无线热点（wifi），原版默认 p2p
pe0 = 'proj/smali/e0.smali'
te0 = io.open(pe0, encoding='utf-8').read()
t_e0 = '    const-string v0, "connection_mode"\n\n    const-string v1, "p2p"'
if t_e0 in te0:
    io.open(pe0, 'w', encoding='utf-8', newline='\n').write(
        te0.replace(t_e0, '    const-string v0, "connection_mode"\n\n    const-string v1, "wifi"', 1))
    print('  e0.smali default connection_mode -> wifi')
# HomeRippleView 低配车机节流（60fps -> ~24fps + 不可见/后台跳过重绘）
pw2 = 'proj/smali/w2.smali'
tw2 = io.open(pw2, encoding='utf-8').read()
t_w2 = (
    '    iput p1, v4, Lcom/mukele/carlife/ui/HomeRippleView;->c:F\n\n'
    '    .line 38\n'
    '    .line 39\n'
    '    invoke-virtual {v4}, Landroid/view/View;->invalidate()V'
)
if t_w2 in tw2:
    io.open(pw2, 'w', encoding='utf-8', newline='\n').write(
        tw2.replace(
            t_w2,
            '    iput p1, v4, Lcom/mukele/carlife/ui/HomeRippleView;->c:F\n\n'
            '    invoke-static {v4}, Lcom/mukele/carlife/box/RippleOpt;->invalidateIfVisible(Landroid/view/View;)V',
            1
        )
    )
    print('  w2.smali HomeRippleView -> RippleOpt.invalidateIfVisible')
else:
    raise SystemExit('!! w2.smali HomeRippleView invalidate anchor not found')
# 删除「左侧」首页布局选项：e0.l(ctx) 若为旧值 1 则回退到 2（简约）
pe0 = 'proj/smali/e0.smali'
te0 = io.open(pe0, encoding='utf-8').read()
t_hl = (
    '    const-string v0, "home_layout"\n\n'
    '    const/4 v1, 0x2\n\n'
    '    invoke-interface {p0, v0, v1}, Landroid/content/SharedPreferences;->getInt(Ljava/lang/String;I)I\n\n'
    '    move-result p0\n\n'
    '    return p0'
)
if t_hl in te0:
    io.open(pe0, 'w', encoding='utf-8', newline='\n').write(
        te0.replace(
            t_hl,
            '    const-string v0, "home_layout"\n\n'
            '    const/4 v1, 0x2\n\n'
            '    invoke-interface {p0, v0, v1}, Landroid/content/SharedPreferences;->getInt(Ljava/lang/String;I)I\n\n'
            '    move-result p0\n\n'
            '    const/4 v0, 0x1\n\n'
            '    if-ne p0, v0, :cond_hl_ok\n\n'
            '    const/4 p0, 0x2\n\n'
            '    :cond_hl_ok\n'
            '    return p0',
            1
        )
    )
    print('  e0.smali home_layout: coerce removed mode 1 -> 2 (simple)')
else:
    raise SystemExit('!! e0.smali home_layout anchor not found')
# w5.smali 首页布局分段器仅保留「滑动」「简约」两项（移除「左侧」）
pw5_hl = 'proj/smali/w5.smali'
tw5_hl = io.open(pw5_hl, encoding='utf-8').read()
t_seg = (
    '    new-array v4, v0, [Ljava/lang/String;\n\n'
    '    .line 393\n'
    '    .line 394\n'
    '    const-string v5, "\\u6ed1\\u52a8"\n\n'
    '    .line 395\n'
    '    .line 396\n'
    '    aput-object v5, v4, v7\n\n'
    '    .line 397\n'
    '    .line 398\n'
    '    const-string v5, "\\u5de6\\u4fa7"\n\n'
    '    .line 399\n'
    '    .line 400\n'
    '    aput-object v5, v4, v6\n\n'
    '    .line 401\n'
    '    .line 402\n'
    '    const-string v5, "\\u7b80\\u7ea6"\n\n'
    '    .line 403\n'
    '    .line 404\n'
    '    aput-object v5, v4, v8'
)
r_seg = (
    '    new-array v4, v8, [Ljava/lang/String;\n\n'
    '    const-string v5, "\\u6ed1\\u52a8"\n\n'
    '    aput-object v5, v4, v7\n\n'
    '    const-string v5, "\\u7b80\\u7ea6"\n\n'
    '    aput-object v5, v4, v6'
)
t_sel = (
    '    invoke-static {v9}, Le0;->l(Landroid/content/Context;)I\n\n'
    '    .line 419\n'
    '    .line 420\n'
    '    .line 421\n'
    '    move-result v9\n\n'
    '    .line 422\n'
    '    invoke-virtual {v5, v9, v4}, Lcom/mukele/carlife/ui/GlassSegmented;->c(ILjava/util/List;)V'
)
r_sel = (
    '    invoke-static {v9}, Le0;->l(Landroid/content/Context;)I\n\n'
    '    move-result v9\n\n'
    '    if-eqz v9, :cond_hl_seg0\n\n'
    '    const/4 v9, 0x1\n\n'
    '    :cond_hl_seg0\n'
    '    invoke-virtual {v5, v9, v4}, Lcom/mukele/carlife/ui/GlassSegmented;->c(ILjava/util/List;)V'
)
if t_seg in tw5_hl and t_sel in tw5_hl:
    tw5_hl = tw5_hl.replace(t_seg, r_seg, 1).replace(t_sel, r_sel, 1)
    io.open(pw5_hl, 'w', encoding='utf-8', newline='\n').write(tw5_hl)
    print('  w5.smali home_layout options -> [swipe, simple]')
else:
    raise SystemExit('!! w5.smali home_layout segmented anchor not found')
# j4.smali 分段器选中索引 1 -> home_layout 2（简约）
pj4 = 'proj/smali/j4.smali'
tj4 = io.open(pj4, encoding='utf-8').read()
t_j4 = (
    '    const-string v2, "home_layout"\n\n'
    '    .line 45\n'
    '    .line 46\n'
    '    invoke-interface {v0, v2, p1}, Landroid/content/SharedPreferences$Editor;->putInt(Ljava/lang/String;I)Landroid/content/SharedPreferences$Editor;'
)
if t_j4 in tj4:
    io.open(pj4, 'w', encoding='utf-8', newline='\n').write(
        tj4.replace(
            t_j4,
            '    const-string v2, "home_layout"\n\n'
            '    if-eqz p1, :cond_j4_0\n\n'
            '    const/4 p1, 0x2\n\n'
            '    :cond_j4_0\n'
            '    invoke-interface {v0, v2, p1}, Landroid/content/SharedPreferences$Editor;->putInt(Ljava/lang/String;I)Landroid/content/SharedPreferences$Editor;',
            1
        )
    )
    print('  j4.smali map segment index 1 -> home_layout 2')
else:
    raise SystemExit('!! j4.smali home_layout anchor not found')
# 扫码上传壁纸 IP 选择：走 BoxNet.pickLanIp()，跳过蜂窝/VPN/虚拟接口
pl5 = 'proj/smali/l5.smali'
tl5 = io.open(pl5, encoding='utf-8').read()
pat_l5 = re.compile(
    r'    invoke-static \{\}, Ljava/net/NetworkInterface;->getNetworkInterfaces\(\)Ljava/util/Enumeration;\n.*?'
    r'    goto :goto_1\s+(?:\.line \d+\s+)*:cond_4\n',
    re.S
)
if pat_l5.search(tl5):
    tl5 = pat_l5.sub(
        '    invoke-static {}, Lcom/mukele/carlife/box/BoxNet;->pickLanIp()Ljava/lang/String;\n\n'
        '    move-result-object v6\n\n'
        '    :cond_4\n',
        tl5, count=1
    )
    io.open(pl5, 'w', encoding='utf-8', newline='\n').write(tl5)
    print('  l5.smali LAN IP -> BoxNet.pickLanIp')
else:
    raise SystemExit('!! l5.smali NetworkInterface anchor not found')
# 设置页自动缩放提示文案与 w6.a0 共用 BoxUi.autoScalePercent
tw = io.open(pw, encoding='utf-8').read()
tw = re.sub(r'3\.2\.34\d \(\d+\)', '3.3\uff08%s\uff09' % kernel_ver, tw)
pat_w5 = re.compile(
    r'([ \t]*)const/16 v9, 0x780\s+'
    r'(?:\.line \d+\s+)+'
    r'if-ne v10, v9, :cond_5\s+'
    r'(?:\.line \d+\s+)+'
    r'const/16 v9, 0x2d0\s+'
    r'(?:\.line \d+\s+)+'
    r'if-ne v8, v9, :cond_5\s+'
    r'(?:\.line \d+\s+)+'
    r'const/16 v8, 0xa0\s+'
    r'(?:\.line \d+\s+)+'
    r'if-gt v4, v8, :cond_5'
)
tw2, n5 = pat_w5.subn(
    r'\1invoke-static {v10, v8, v4}, Lcom/mukele/carlife/box/BoxUi;->autoScalePercent(III)I\n\n'
    r'\1move-result v8\n\n'
    r'\1const/16 v9, 0x64\n\n'
    r'\1if-eq v8, v9, :cond_5',
    tw,
    count=1
)
if n5 != 1:
    raise SystemExit('!! w5.smali auto-scale anchor not found')
io.open(pw, 'w', encoding='utf-8', newline='\n').write(tw2)
print('  w5.smali autoScalePercent injected')

# w6.a0：自动 DPI 计算改为 BoxUi.autoScalePercent（160dpi 车机 -> 140% / 224dpi）
pw6 = 'proj/smali/w6.smali'
t6 = io.open(pw6, encoding='utf-8').read()
pat_w6 = re.compile(
    r'([ \t]*)const/16 v1, 0x780\s+'
    r'(?:\.line \d+\s+)+'
    r'if-ne v2, v1, :cond_4\s+'
    r'(?:\.line \d+\s+)+'
    r'const/16 v1, 0x2d0\s+'
    r'(?:\.line \d+\s+)+'
    r'if-ne v0, v1, :cond_4\s+'
    r'(?:\.line \d+\s+)+'
    r'const/16 v0, 0xa0\s+'
    r'(?:\.line \d+\s+)+'
    r'if-gt p0, v0, :cond_4\s+'
    r'(?:\.line \d+\s+)+'
    r'const/16 v0, 0x6d60\s+'
    r'(?:\.line \d+\s+)+'
    r'div-int/2addr v0, p0\s+'
    r'(?:\.line \d+\s+)+'
    r'goto :goto_3\s+'
    r'(?:\.line \d+\s+)+'
    r':cond_4\s+'
    r'const/16 v0, 0x64\s+'
    r'(?:\.line \d+\s+)+'
    r':goto_3\s+'
    r'return v0'
)
t62, n6 = pat_w6.subn(
    r'\1invoke-static {v2, v0, p0}, Lcom/mukele/carlife/box/BoxUi;->autoScalePercent(III)I\n\n'
    r'\1move-result v0\n\n'
    r'\1return v0',
    t6,
    count=1
)
if n6 != 1:
    raise SystemExit('!! w6.smali auto-scale anchor not found')
io.open(pw6, 'w', encoding='utf-8', newline='\n').write(t62)
print('  w6.smali autoScalePercent injected')
p = 'proj/smali/com/baidu/carlifevehicle/CarlifeActivity.smali'
t = io.open(p, encoding='utf-8').read()
call = ('    # 待机地面：endfield 深色等高线（BoardBackdrop，按 connection_mode 平移）\n'
        '    invoke-static/range {p0 .. p0}, LExtras;->installBackdrop(Landroid/app/Activity;)V\n\n'
        '    # 首页连接方式切换：动作转发给 CarLife 自己的 sideNav*\n'
        '    invoke-static/range {p0 .. p0}, Lcom/mukele/carlife/box/BoxModeSwitch;->attach(Landroid/app/Activity;)V\n\n'
        '    # 待机页盒子卡片：布局挂好后由 BoxDesktop 填卡片（找不到宿主容器会自动跳过）\n'
        '    invoke-static/range {p0 .. p0}, Lcom/mukele/carlife/box/BoxDesktop;->attach(Landroid/app/Activity;)V\n\n'
        '    # 启动行为：按设置自动拉起默认卡片，必要时到点关闭自己省内存\n'
        '    invoke-static/range {p0 .. p0}, Lcom/mukele/carlife/box/BoxBoot;->apply(Landroid/app/Activity;)V\n\n    ')
if 'Lcom/mukele/carlife/box/BoxDesktop;->attach' in t:
    print('  already injected')
else:
    m = re.search(r'\.method([^\n]*)onCreate\(Landroid/os/Bundle;\)V\n', t)
    if not m:
        raise SystemExit('!! onCreate not found')
    start = m.start()
    end = t.index('.end method', start)
    body = t[start:end]
    cut = body.rindex('return-void')
    # onCreate 的 .locals 是 26，p0 落在 v26；invoke-static 的 35c 编码只认 v0..v15，
    # 这里必须用 range 形式（旧工程踩过 "Invalid register: v26"）
    t = t[:start] + body[:cut] + call + body[cut:] + t[end:]
    io.open(p, 'w', encoding='utf-8', newline='\n').write(t)
    print('  injected BoxDesktop.attach() before final return-void')
PY
  "$PY" scripts/patch_aoa_handshake.py proj || exit 1
}

build_apk() {
  echo "== 5/6 打包签名"
  rm -rf "$ASCII"
  mkdir -p "$ASCII"
  cp -r proj "$ASCII/proj"
  ( cd "$ASCII" && "$JH/bin/java" -jar "$APKTOOL" b proj -o unsigned.apk ) > "$LOG" 2>&1 \
      || { echo "!! apktool build failed"; tail -25 "$LOG"; exit 1; }
  "$BT/zipalign.exe" -f -p 4 "$ASCII/unsigned.apk" "$ASCII/aligned.apk"
  rm -f signed.apk
  "$JH/bin/java" -jar "$BT/lib/apksigner.jar" sign \
      --ks "$(cygpath -w "$KS")" --ks-pass "pass:$KSPASS" --ks-key-alias "$KSALIAS" \
      --key-pass "pass:$KSPASS" --out "$ASCII/signed.apk" "$ASCII/aligned.apk"
  cp "$ASCII/signed.apk" signed.apk
}

verify() {
  echo "== 6/6 自检"
  "$JH/bin/java" -jar "$BT/lib/apksigner.jar" verify signed.apk && echo "  SIGN OK"

  # 签名指纹断言：变了就意味着"这版在设备上装不上去（除非先卸载）"，必须在发货前拦住
  cert=$("$JH/bin/java" -jar "$BT/lib/apksigner.jar" verify --print-certs signed.apk 2>/dev/null \
      | grep -oE 'certificate SHA-256 digest: [0-9a-f]{64}' | head -1 | awk '{print $NF}')
  if [ "$cert" != "$EXPECT_CERT" ]; then
    echo "!! 签名指纹变成 ${cert:-<空>}"
    echo "!! 期望 $EXPECT_CERT"
    echo "!! 换 keystore 等于换应用身份：设备上必须先卸载旧包，且用户配置会丢。"
    echo "!! 确认要换就 EXPECT_CERT=$cert 重跑；否则恢复 keystore/debug.keystore。"
    exit 1
  fi
  echo "  cert OK ($cert)"

  "$PY" scripts/verify.py signed.apk
  cp signed.apk "dist/carlife-desktop-3.3-$SUFFIX.apk"

  # 版本号推进留给下一次构建：这一版失败了不占用号段
  echo $((VCODE + 1)) > "$VERSION_FILE"

  sha=$(sha256sum signed.apk | cut -d' ' -f1)
  size=$(stat -c%s signed.apk)
  echo "  产物 dist/carlife-desktop-3.3-$SUFFIX.apk  $size B  ver=$VCODE  sha256 $sha"
  echo "  下一版 versionCode: $(cat "$VERSION_FILE")"
}

# 条件上下文里的 set -e 不生效（旧工程因此装过两次"没注入的包"），每一步都显式判失败
if ! { mk_proj || exit 1; patch_res || exit 1; build_java || exit 1; inject_hook || exit 1; build_apk || exit 1; } > "$LOG" 2>&1; then
  echo "!! BUILD FAILED — tail of $LOG:"
  tail -40 "$LOG"
  exit 1
fi
tail -12 "$LOG"
verify
echo DONE
