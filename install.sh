#!/usr/bin/env bash
# 装上/更新设备上的 CarLife（默认 dist 里最新的包）
#
#   bash install.sh                  # 覆盖更新（install -r）
#   bash install.sh <apk>            # 指定包
#   bash install.sh --uninstall      # 显式卸载（会清掉 CarLife 自己的设置与卡片配置）
#   bash install.sh --start          # 装完直接拉起 CarlifeActivity
#
# 为什么需要这个脚本：能不能"直接覆盖"只取决于两件事 —— 签名与设备上那个包一致、versionCode 不小于它。
# 签名由 build.sh 的指纹断言守住，versionCode 由 version.txt 自动推进；这个脚本负责把
# "设备上现在是什么版本 / 装失败了到底是哪一条原因 / 需要卸载会丢什么" 直接说清楚，
# 而不是丢一段 INSTALL_FAILED_* 让人猜。
set -u
cd "$(dirname "$0")"
PY=${PY:-python}

PKG=com.baidu.carlifevehicle
ACT=$PKG/com.baidu.carlifevehicle.CarlifeActivity

find_adb() {
  if [ -n "${ADB:-}" ] && [ -x "$ADB" ]; then echo "$ADB"; return; fi
  if command -v adb >/dev/null 2>&1; then command -v adb; return; fi
  local c
  for c in \
    "$HOME/AppData/Local/Android/Sdk/platform-tools/adb.exe" \
    "/c/Android/Sdk/platform-tools/adb.exe" \
    "/c/platform-tools/adb.exe" \
    "/d/platform-tools/adb.exe" \
    /f/AI开发/DSH/android-toolchain/*/platform-tools/adb.exe
  do
    [ -x "$c" ] && { echo "$c"; return; }
  done
  echo ""
}

ADB_BIN=$(find_adb)
if [ -z "$ADB_BIN" ]; then
  echo "!! 找不到 adb。设 ADB=<adb 路径> 再跑，例如："
  echo "   ADB=C:/Users/you/AppData/Local/Android/Sdk/platform-tools/adb.exe bash install.sh"
  exit 2
fi

if ! "$ADB_BIN" get-state >/dev/null 2>&1; then
  echo "!! adb 在 $ADB_BIN，但没有设备/模拟器在线（adb devices 为空）"
  "$ADB_BIN" devices
  exit 2
fi

MODE=install
APK=""
for a in "$@"; do
  case "$a" in
    --uninstall) MODE=uninstall ;;
    --start) MODE=start ;;
    -*) echo "!! 未知参数 $a"; exit 2 ;;
    *) APK=$a ;;
  esac
done

if [ "$MODE" = "uninstall" ]; then
  echo "== 卸载 $PKG（会清掉连接设置与卡片配置）"
  "$ADB_BIN" shell pm uninstall "$PKG"
  exit $?
fi

if [ "$MODE" = "start" ]; then
  "$ADB_BIN" shell am start -n "$ACT"
  exit $?
fi

if [ -z "$APK" ]; then
  # 不能靠 `ls -t`：MSYS 的 ls 在 NTFS 上给出的顺序不是 mtime 顺序（踩过，装成了旧包）。
  # 按文件名里的 versionCode 取最大，原始数据是 Python 读的，顺序可复核。
  APK=$("$PY" - <<'PYEOF'
import glob, os, re
files = glob.glob('dist/CarLife-*.apk')
def key(f):
    m = re.search(r'(\d+)\.apk$', f)
    return ((int(m.group(1)) if m else -1), os.path.getmtime(f))
print(max(files, key=key) if files else '')
PYEOF
)
fi
if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  echo "!! 没有可装的包（dist/CarLife-*.apk），先跑 bash build.sh"
  exit 2
fi

echo "== 包：$APK"
echo "== 设备上现状："
installed=$("$ADB_BIN" shell dumpsys package "$PKG" 2>/dev/null | grep -E 'versionCode=|versionName=' | head -2 | tr -d '\r')
if [ -n "$installed" ]; then
  echo "$installed" | sed 's/^/     /'
else
  echo "     （未安装）"
fi

echo "== 覆盖安装"
out=$("$ADB_BIN" install -r "$APK" 2>&1)
echo "$out" | sed 's/^/     /'

case "$out" in
  *Success*)
    after=$("$ADB_BIN" shell dumpsys package "$PKG" 2>/dev/null | grep -E 'versionName=' | head -1 | tr -d '\r')
    echo "== 安装成功 $after"
    echo "== 启动：$ADB_BIN shell am start -n $ACT"
    ;;
  *UPDATE_INCOMPATIBLE*|*"signatures do not match"*|*"Signature"*)
    echo
    echo "!! 设备上那个 $PKG 是**另一个证书**签的，Android 不允许覆盖。"
    echo "!! 只能先卸载一次（会丢 CarLife 自身的连接设置与卡片配置），之后再升级就一直是覆盖了："
    echo "     bash install.sh --uninstall && bash install.sh"
    echo "!! 如果不想丢配置：先在设备上导出 /data/data/$PKG/shared_prefs/carlife_settings.xml，装完再放回去（需 root）。"
    ;;
  *VERSION_DOWNGRADE*)
    echo
    echo "!! 这版的 versionCode 比设备上低，系统拒绝降级。"
    echo "!! 用 bash build.sh 重新出包（version.txt 会自动 +1），或显式给更大的号："
    echo "     bash build.sh merge$(date +%m%d) 900"
    ;;
  *INSUFFICIENT_STORAGE*)
    echo
    echo "!! 车机存储不足，先清理再装。"
    ;;
  *)
    echo
    echo "!! 安装失败，上面的原始输出就是原因；不要再重复执行，先按错误码处理。"
    exit 1
    ;;
esac
