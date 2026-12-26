# -*- coding: utf-8 -*-
"""APK 安全瘦身（仅处理构建产物 proj/，不动 base/，不改资源 ID，不动 dex）：
  1. 用 1x1 透明 PNG 替换已弃用的 qr_feedback_group.png（保留 0x7f050068 ID）。
  2. 对 terrain_map.jpg 做渐进式 JPEG 压缩（保持 1600x720 与文件名不变）。
  3. 删除非中/英的 values-<locale> 目录，显著缩减 resources.arsc。
"""
import os
import re
import shutil
import sys
from PIL import Image

PROJ = sys.argv[1] if len(sys.argv) > 1 else 'proj'

# 常见 Android 资源非语言修饰符前缀
KEEP_QUAL_RE = re.compile(
    r'^(?:v\d+|w\d+dp|h\d+dp|sw\d+dp|land|port|night|notnight|small|normal|large|xlarge|'
    r'ldpi|mdpi|hdpi|xhdpi|xxhdpi|xxxhdpi|nodpi|anydpi|tvdpi|car|desk|television|appliance|watch)$'
)
KEEP_LOCALES = {'zh', 'zh-rCN'}


def is_keep_values_dir(name):
    if name == 'values':
        return True
    if not name.startswith('values-'):
        return True
    suffix = name[len('values-'):]
    # 带 region 的 b+sr+Latn 等一律视为外语
    if suffix.startswith('b+'):
        return False
    # 拆分成语言-修饰符
    if suffix in KEEP_LOCALES:
        return True
    # 例如 values-v21 / values-night-v21 / values-w820dp
    parts = suffix.split('-')
    if all(KEEP_QUAL_RE.match(p) for p in parts):
        return True
    return False


def shrink_qr():
    p = os.path.join(PROJ, 'res', 'drawable-nodpi', 'qr_feedback_group.png')
    if os.path.exists(p):
        old = os.path.getsize(p)
        img = Image.new('RGBA', (1, 1), (0, 0, 0, 0))
        img.save(p, 'PNG', optimize=True)
        print('  qr_feedback_group.png: %d -> %d B' % (old, os.path.getsize(p)))


def shrink_terrain():
    p = os.path.join(PROJ, 'res', 'drawable-nodpi', 'terrain_map.jpg')
    if os.path.exists(p):
        old = os.path.getsize(p)
        img = Image.open(p).convert('RGB')
        img.save(p, 'JPEG', quality=56, optimize=True, progressive=True)
        print('  terrain_map.jpg: %d -> %d B' % (old, os.path.getsize(p)))


def strip_locales():
    res_dir = os.path.join(PROJ, 'res')
    removed = 0
    for name in sorted(os.listdir(res_dir)):
        full = os.path.join(res_dir, name)
        if not os.path.isdir(full) or not name.startswith('values-'):
            continue
        if not is_keep_values_dir(name):
            shutil.rmtree(full)
            removed += 1
    print('  stripped %d unused values-<locale> dirs' % removed)


def main():
    shrink_qr()
    shrink_terrain()
    strip_locales()


if __name__ == '__main__':
    main()
