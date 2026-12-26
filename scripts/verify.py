# -*- coding: utf-8 -*-
"""产物自检：不依赖 androguard，只用 zipfile + build-tools 的 aapt2。

检查的每一项都是"错了会真出事"的：
  - 包名/版本：决定能不能覆盖安装、设置页版本行与包信息是否一致
  - 启动 Activity：改错等于开机点不开
  - dex 里的 box 类：注入成功但类没打进包，是这套工程最容易犯的错
  - 新增布局 id：id 没进 resources.arsc，getIdentifier 会返回 0，卡片区静默空白
"""
import os
import subprocess
import sys
import zipfile

APK = sys.argv[1] if len(sys.argv) > 1 else 'signed.apk'
BT = os.environ.get('BT', r'/c/Users/AOMMASTER/WorkBuddy/2026-10-20-22-26-27/build_env/android-sdk/build-tools/33.0.2')


def win_path(p):
    """/c/xxx 是 MSYS 路径，Windows 上的 aapt2.exe 不认，必须转成 C:/xxx。"""
    if len(p) > 2 and p[0] == '/' and p[2] == '/':
        return p[1].upper() + ':' + p[2:]
    return p


AAPT2 = win_path(os.path.join(BT, 'aapt2.exe'))

EXPECT_PKG = 'com.baidu.carlifevehicle'
EXPECT_ACT = 'com.baidu.carlifevehicle.CarlifeActivity'
EXPECT_VCODE_PREFIX = '3.3-'
BOX_CLASSES = [
    b'Lcom/mukele/carlife/box/BoxCard;',
    b'Lcom/mukele/carlife/box/BoxStore;',
    b'Lcom/mukele/carlife/box/BoxIcons;',
    b'Lcom/mukele/carlife/box/BoxLaunch;',
    b'Lcom/mukele/carlife/box/BoxUi;',
    b'Lcom/mukele/carlife/box/BoxDesktop;',
    b'Lcom/mukele/carlife/box/BoxPicker;',
    b'Lcom/mukele/carlife/box/BoxManageActivity;',
    b'Lcom/mukele/carlife/box/BoxBoot;',
    b'Lcom/mukele/carlife/box/BoxModeSwitch;',
    b'Lcom/mukele/carlife/box/BoxRename;',
    b'Lcom/mukele/carlife/box/BoxToast;',
    b'Lcom/mukele/carlife/box/BoxNet;',
    b'Lcom/mukele/carlife/box/RippleOpt;',
    b'Lcom/mukele/carlife/box/AoaFast;',
    b'Lcom/mukele/carlife/box/SettingsNav;',
    b'LBoxWallpaperPicker;',
    b'LExtras;',
    b'LBoardBackdrop;',
]
NEW_IDS = ['desktopAppGrid', 'desktopAppCol', 'desktopAppPager',
           'desktopAppPrev', 'desktopAppPage', 'desktopAppNext',
           # 首页三种模式（简约 / 滑动 / 左侧）各有一个卡片宿主，缺一个那套布局就没卡片
           'desktopAppGridSwipe', 'desktopAppColSwipe', 'desktopAppPagerSwipe',
           'desktopAppGridSide', 'desktopAppColSide', 'desktopAppPagerSide',
           'rowBoxManage', 'tvBoxManageCount']

ok = True


def check(name, cond, extra=''):
    global ok
    ok = ok and bool(cond)
    print(('PASS  ' if cond else 'FAIL  ') + name + (('  ' + str(extra)) if extra else ''))


def badging():
    try:
        out = subprocess.run([AAPT2, 'dump', 'badging', APK],
                             capture_output=True, text=True, timeout=120).stdout
    except Exception as e:  # aapt2 不在预期位置时不要让整条自检断掉
        print('  !! aapt2 unavailable: %s' % e)
        return ''
    return out


b = badging()
pkg = ''
vcode = ''
vname = ''
launch = ''
for line in b.splitlines():
    if line.startswith('package:'):
        for part in line.split():
            if part.startswith('name='):
                pkg = part[5:].strip("'")
            elif part.startswith('versionCode='):
                vcode = part[12:].strip("'")
            elif part.startswith('versionName='):
                vname = part[12:].strip("'")
    elif line.startswith('launchable-activity:'):
        for part in line.split():
            if part.startswith('name='):
                launch = part[5:].strip("'")

check('package is com.baidu.carlifevehicle', pkg == EXPECT_PKG, pkg or '(aapt2 missing)')
check('versionName 3.3-*', vname.startswith(EXPECT_VCODE_PREFIX), vname)
check('versionCode numeric', vcode.isdigit(), vcode)
check('launch activity unchanged', launch == EXPECT_ACT, launch)

z = zipfile.ZipFile(APK)
names = z.namelist()
check('classes.dex present', 'classes.dex' in names)
dex = z.read('classes.dex') if 'classes.dex' in names else b''
for cls in BOX_CLASSES:
    check('dex has ' + cls.decode(), cls in dex)

arsc = z.read('resources.arsc') if 'resources.arsc' in names else b''
for rid in NEW_IDS:
    # 资源名在 arsc 的字符串池里是 UTF-8（个别设备包是 UTF-16），两种都认
    hit = rid.encode('utf-8') in arsc or rid.encode('utf-16-le') in arsc
    check('resource id name: ' + rid, hit)

# 旧的系统原生 Activity 不能被我们的 smali 顶掉
check('BaseActivity classes intact',
      b'Lcom/baidu/carlifevehicle/CarlifeActivity;' in dex)
check('dex has autoScalePercent', b'autoScalePercent' in dex)

# 布局模板必须真的是新版（曾经因为模板没被 cp 进 proj，连续两版装的都是旧版待机页）
layout = z.read('res/layout/home_layout_simple.xml') if 'res/layout/home_layout_simple.xml' in names else b''
# 这两处只存在于新版竖卡模板里（旧版既没有连接卡眉标，也没有卡片区翻页条）
check('layout is the card version',
      b'// CARLIFE' in layout and b'1 / 1' in layout)

# 三份布局都要被打进包（只换 simple 会让"滑动/左侧"退回没有卡片的旧页）
for lay in ('home_layout_swipe', 'home_layout_side'):
    raw = z.read('res/layout/%s.xml' % lay) if ('res/layout/%s.xml' % lay) in names else b''
    # id 名不在二进制 layout 里（在 resources.arsc，上面已断言），这里看翻页条的默认文案与箭头
    check('layout %s carries cards' % lay,
          b'1 / 1' in raw and '\u2039'.encode('utf-8') in raw)

# 卡片底必须是 endfield panel（换色板时最容易只改 Java 忘了 drawable）
try:
    tree = subprocess.run([AAPT2, 'dump', 'xmltree', '--file',
                           'res/drawable/bg_desktop_card.xml', APK],
                          capture_output=True, text=True, timeout=120).stdout.lower()
except Exception:
    tree = ''
check('card drawable is endfield panel', '1f2326' in tree and '323a3f' in tree, 'aapt2 xmltree')

# 待机地面纹理：缺了它 BoardBackdrop 会退化成纯色（不崩，但背景就不是 endfield 的等高线了）
check('terrain map packaged', 'res/drawable-nodpi/terrain_map.jpg' in names)

# 清单断言：FileProvider authority 使用 com.baidu.carlifevehicle.fileprovider 且包含 QUERY_ALL_PACKAGES
try:
    mtree = subprocess.run([AAPT2, 'dump', 'xmltree', '--file', 'AndroidManifest.xml', APK],
                           capture_output=True, text=True, timeout=120).stdout
except Exception:
    mtree = ''
check('manifest has carlife fileprovider',
      'com.baidu.carlifevehicle.fileprovider' in mtree
      and 'com.baidu.carlifevehicle.mod.fileprovider' not in mtree)
check('manifest has QUERY_ALL_PACKAGES', 'android.permission.QUERY_ALL_PACKAGES' in mtree)

# 内容指纹：apk 整体 sha256 每版都不同（apktool 会把当前时间写进 zip 条目），
# 要判断"是不是同一份代码"只能看 dex 与 layout 的摘要。
import hashlib
print('FINGERPRINT dex=%s layout=%s' % (
    hashlib.sha256(dex).hexdigest()[:16],
    hashlib.sha256(layout).hexdigest()[:16]))
print('RESULT:', 'ALL PASS' if ok else 'HAS FAILURES')
sys.exit(0 if ok else 1)
