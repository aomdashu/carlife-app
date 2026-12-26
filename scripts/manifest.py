# -*- coding: utf-8 -*-
"""清单改写：包名、版本号、注册盒子卡片管理页。

用法： python scripts/manifest.py proj <suffix> <versionCode>

使用原版包名 com.baidu.carlifevehicle：
  - 直接承接车机原厂系统桌面、方控按键与互联白名单入口；
  - FileProvider authority 同步保持 com.baidu.carlifevehicle.fileprovider；
  - 组件名在清单里都是全限定名（com.baidu.carlifevehicle.CarlifeActivity 等）。
"""
import io
import os
import re
import sys

PROJ = sys.argv[1] if len(sys.argv) > 1 else 'proj'
SUFFIX = sys.argv[2] if len(sys.argv) > 2 else 'merge1'
VCODE = sys.argv[3] if len(sys.argv) > 3 else '670'

BASE_PKG = 'com.baidu.carlifevehicle'
TARGET_PKG = 'com.baidu.carlifevehicle'
VNAME = '3.3-%s' % SUFFIX

ACTIVITY = '''        <activity android:configChanges="fontScale|keyboard|keyboardHidden|navigation|orientation|screenSize|touchscreen" android:exported="false" android:screenOrientation="landscape" android:name="com.mukele.carlife.box.BoxManageActivity" />
'''


def patch_manifest():
    p = os.path.join(PROJ, 'AndroidManifest.xml')
    t = io.open(p, encoding='utf-8').read()

    # 幂等：兼容从旧 .mod 或原版基线统一切换到 TARGET_PKG
    t = re.sub(r'package="%s(\.mod)?"' % re.escape(BASE_PKG),
               'package="%s"' % TARGET_PKG, t, count=1)
    t = re.sub(r'android:authorities="%s(\.mod)?\.fileprovider"' % re.escape(BASE_PKG),
               'android:authorities="%s.fileprovider"' % TARGET_PKG, t, count=1)
    t = re.sub(r'android:versionName="[^"]*"',
               'android:versionName="%s"' % VNAME, t, count=1)
    t = re.sub(r'android:versionCode="[^"]*"',
               'android:versionCode="%s"' % VCODE, t, count=1)

    # 默认禁用 HomeAlias，避免车机按主页键时弹出桌面选择器或抢焦点；
    # 用户在「高级功能 -> 启动行为 -> 设为桌面」主动开启时再动态启用。
    t_home, n_home = re.subn(
        r'(<activity-alias\b[^>]*android:name="com\.mukele\.carlife\.HomeAlias"[^>]*android:enabled=")true(")',
        r'\1false\2',
        t,
        count=1
    )
    if n_home != 1:
        # 兼容 enabled 属性写在 name 之后的顺序
        t_home, n_home = re.subn(
            r'(<activity-alias\b[^>]*android:enabled=")true("[^>]*android:name="com\.mukele\.carlife\.HomeAlias")',
            r'\1false\2',
            t,
            count=1
        )
    if n_home == 1:
        t = t_home
        print('  HomeAlias default enabled=false')
    elif 'com.mukele.carlife.HomeAlias' in t and 'enabled="false"' in t:
        print('  HomeAlias already enabled=false')
    else:
        raise SystemExit('!! HomeAlias not found in manifest')

    if 'BoxManageActivity' in t:
        print('  activity already registered')
    elif '</application>' in t:
        t = t.replace('</application>', ACTIVITY + '    </application>', 1)
        print('  BoxManageActivity registered')
    else:
        raise SystemExit('!! </application> missing in manifest')

    io.open(p, 'w', encoding='utf-8', newline='\n').write(t)
    print('  manifest: %s / %s / %s' % (TARGET_PKG, VNAME, VCODE))


def patch_apktool_yml():
    """aapt link 的版本以 apktool.yml 为准，两边必须同步，否则 aapt dump badging 会和设置页对不上。"""
    p = os.path.join(PROJ, 'apktool.yml')
    if not os.path.exists(p):
        print('  !! apktool.yml missing')
        return
    t = io.open(p, encoding='utf-8').read()
    t = re.sub(r'versionCode: \d+', 'versionCode: %s' % VCODE, t, count=1)
    t = re.sub(r'versionName: [^\n]+', 'versionName: %s' % VNAME, t, count=1)
    io.open(p, 'w', encoding='utf-8', newline='\n').write(t)
    print('  apktool.yml version synced')


def patch_app_name():
    p = os.path.join(PROJ, 'res', 'values', 'strings.xml')
    if not os.path.exists(p):
        print('  !! strings.xml missing')
        return
    t = io.open(p, encoding='utf-8').read()
    t2 = re.sub(r'<string name="app_name">[^<]*</string>',
                '<string name="app_name">carlife-desktop</string>', t, count=1)
    if t2 == t:
        raise SystemExit('!! app_name anchor not found in strings.xml')
    io.open(p, 'w', encoding='utf-8', newline='\n').write(t2)
    print('  strings.xml app_name -> carlife-desktop')


def patch_device_filter():
    """补齐 AOA accessory 声明与 2d00..2d05 显式 PID，方便车机记住「默认用于此 USB 设备」不再反复弹窗。"""
    p = os.path.join(PROJ, 'res', 'xml', 'device_filter.xml')
    if not os.path.exists(p):
        print('  !! device_filter.xml missing')
        return
    t = io.open(p, encoding='utf-8').read()
    if 'usb-accessory' in t:
        return
    extra = (
        '    <usb-accessory manufacturer="Baidu" model="CarLife" version="1.0.0" />\n'
        '    <usb-accessory manufacturer="Baidu" model="CarLife" />\n'
        '    <usb-device vendor-id="6353" product-id="11520" />\n'
        '    <usb-device vendor-id="6353" product-id="11521" />\n'
        '    <usb-device vendor-id="6353" product-id="11522" />\n'
        '    <usb-device vendor-id="6353" product-id="11523" />\n'
        '    <usb-device vendor-id="6353" product-id="11524" />\n'
        '    <usb-device vendor-id="6353" product-id="11525" />\n'
    )
    t2 = t.replace('</resources>', extra + '</resources>', 1)
    if t2 != t:
        io.open(p, 'w', encoding='utf-8', newline='\n').write(t2)
        print('  device_filter.xml: added AOA usb-accessory & explicit PIDs')


patch_manifest()
patch_apktool_yml()
patch_app_name()
patch_device_filter()
