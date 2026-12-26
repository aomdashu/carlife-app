# -*- coding: utf-8 -*-
"""设置页布局调整：
  1. 把 rowBootStart（开机自启 CarLife）从 pageConn 移到 pageBoot（高级功能 → 启动行为）。
  2. 把 pageBoot 原先 4 列横排卡片改为与其他设置页一致的纵向列表行。
  3. 保留所有 @id/ 原样不变，以满足 ViewBinding (w5.smali) 及 BoxBoot.java 强依赖。
"""
import io
import os
import re
import sys

PROJ = sys.argv[1] if len(sys.argv) > 1 else 'proj'


def _list_row(row_id, title, desc, value_id, value_text):
    return (
        '                        <LinearLayout android:gravity="center_vertical" android:orientation="horizontal" '
        'android:id="@+id/%s" android:focusable="true" android:clickable="true" '
        'android:paddingTop="14.0dip" android:paddingBottom="14.0dip" '
        'android:layout_width="fill_parent" android:layout_height="wrap_content" '
        'android:paddingStart="16.0dip" android:paddingEnd="16.0dip">\n'
        '                            <LinearLayout android:orientation="vertical" '
        'android:layout_width="0.0dip" android:layout_height="wrap_content" android:layout_weight="1.0">\n'
        '                                <TextView android:textSize="15.0sp" android:textColor="#FFEDEDED" '
        'android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="%s" />\n'
        '                                <TextView android:textSize="12.0sp" android:textColor="#FFA3A3A3" '
        'android:layout_width="wrap_content" android:layout_height="wrap_content" android:layout_marginTop="3.0dip" '
        'android:text="%s" />\n'
        '                            </LinearLayout>\n'
        '                            <TextView android:textSize="13.0sp" android:singleLine="true" '
        'android:ellipsize="end" android:textColor="#FFA3A3A3" android:id="@+id/%s" '
        'android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="%s" />\n'
        '                        </LinearLayout>'
    ) % (row_id, title, desc, value_id, value_text)


def patch_one(rel):
    p = os.path.join(PROJ, rel)
    if not os.path.exists(p):
        print('  skip missing %s' % rel)
        return
    t = io.open(p, encoding='utf-8').read()

    # 1) 从 pageConn 抽出 divider + rowBootStart，保留父容器 </LinearLayout>
    pat_boot = re.compile(
        r'\n[ \t]*<View android:background="#FF2A3034" android:layout_width="fill_parent" android:layout_height="1\.0dip" />\n'
        r'([ \t]*<LinearLayout android:gravity="center_vertical" android:orientation="horizontal" android:id="@id/rowBootStart".*?'
        r'<com\.mukele\.carlife\.ui\.GlassToggle android:id="@id/glassBootStart"[^>]*/>\s*</LinearLayout>)',
        re.S
    )
    m = pat_boot.search(t)
    if not m:
        raise SystemExit('!! rowBootStart block not found in %s' % rel)
    row_boot_start = m.group(1)
    # 去掉原 pageConn 行里多余的 marginStart="13.0dip"（无图标）
    row_boot_start = row_boot_start.replace(' android:layout_marginStart="13.0dip"', '', 1)
    t = t[:m.start()] + t[m.end():]

    # 2) 将 pageBoot 整个内容替换成统一的纵向列表行
    pat_page = re.compile(
        r'(<ScrollView android:id="@\+id/pageBoot"[^>]*>\s*'
        r'<LinearLayout android:orientation="vertical" android:layout_width="fill_parent" android:layout_height="wrap_content">\s*'
        r'<TextView[^>]*android:text="开机与启动" />\n)'
        r'.*?'
        r'(\s*</LinearLayout>\s*</ScrollView>)',
        re.S
    )
    mp = pat_page.search(t)
    if not mp:
        raise SystemExit('!! pageBoot block not found in %s' % rel)

    div = '                        <View android:background="#FF2A3034" android:layout_width="fill_parent" android:layout_height="1.0dip" />\n'
    new_body = (
        '                    <LinearLayout android:orientation="vertical" android:background="@drawable/bg_glass_card" '
        'android:layout_width="fill_parent" android:layout_height="wrap_content">\n'
        + row_boot_start + '\n'
        + div
        + _list_row('rowBootEnable', '启动后自动打开卡片', '启动 CarLife 后自动打开默认卡片的 App', 'tvBootEnable', '关') + '\n'
        + div
        + _list_row('rowBootCard', '默认启动卡片', '默认启动 CarLife 车机端，也可改选已添加卡片', 'tvBootCard', 'CarLife 车机端 &#8250;') + '\n'
        + div
        + _list_row('rowBootExit', '后台自动退出', '切到后台或被其他互联接管后，按设定时长断开退出', 'tvBootExit', '1分钟 &#8250;') + '\n'
        + div
        + _list_row('rowBootHome', '设为桌面', '默认关闭避免抢主页键；开启后按 HOME 键回 CarLife', 'tvBootHome', '关') + '\n'
        + div
        + _list_row('rowBoxManage', '卡片管理', '添加、排序、重命名、隐藏或移除首页应用卡片', 'tvBoxManageCount', '管理 &#8250;') + '\n'
        + '                    </LinearLayout>'
    )
    t = t[:mp.start()] + mp.group(1) + new_body + mp.group(2) + t[mp.end():]

    # 3) 简化「关于」页反馈卡片：保留反馈群1(1102404766)，第二项改为桌面群(1138931481)，移除扫码图，简化底部文本
    pat_about = re.compile(
        r'(<LinearLayout android:orientation="horizontal" android:background="@drawable/bg_glass_card" '
        r'android:padding="16\.0dip" android:layout_width="fill_parent" android:layout_height="wrap_content" '
        r'android:layout_marginTop="14\.0dip">\s*'
        r'<LinearLayout android:orientation="vertical" android:layout_width="0\.0dip" '
        r'android:layout_height="wrap_content" android:layout_weight="1\.0">.*?'
        r'android:text="群内反馈更快" />\s*</LinearLayout>\s*</LinearLayout>)',
        re.S
    )
    ma = pat_about.search(t)
    if not ma:
        raise SystemExit('!! pageAbout feedback card not found in %s' % rel)

    new_about = (
        '<LinearLayout android:orientation="vertical" android:background="@drawable/bg_glass_card" '
        'android:padding="16.0dip" android:layout_width="fill_parent" android:layout_height="wrap_content" '
        'android:layout_marginTop="14.0dip">\n'
        '                        <TextView android:textSize="15.0sp" android:textStyle="bold" android:textColor="#FFEDEDED" '
        'android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="交流反馈" />\n'
        '                        <LinearLayout android:orientation="horizontal" android:layout_width="fill_parent" '
        'android:layout_height="wrap_content" android:layout_marginTop="12.0dip">\n'
        '                            <LinearLayout android:orientation="vertical" android:background="@drawable/bg_qr_filecard" '
        'android:padding="10.0dip" android:layout_width="0.0dip" android:layout_height="wrap_content" '
        'android:layout_weight="1.0" android:layout_marginEnd="8.0dip">\n'
        '                                <TextView android:textSize="11.0sp" android:textColor="#FFA3A3A3" '
        'android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="carlife 反馈群 1" />\n'
        '                                <LinearLayout android:gravity="center_vertical" android:orientation="horizontal" '
        'android:layout_width="fill_parent" android:layout_height="wrap_content" android:layout_marginTop="3.0dip">\n'
        '                                    <TextView android:textSize="15.0sp" android:textStyle="bold" android:textColor="#FFEDEDED" '
        'android:id="@id/tvFeedbackQQGroup" android:layout_width="0.0dip" android:layout_height="wrap_content" '
        'android:text="1102404766" android:layout_weight="1.0" />\n'
        '                                    <TextView android:textSize="12.0sp" android:textColor="#FFB8FF3D" '
        'android:id="@id/btnCopyQQGroup" android:paddingTop="4.0dip" android:paddingBottom="4.0dip" '
        'android:focusable="true" android:clickable="true" android:layout_width="wrap_content" '
        'android:layout_height="wrap_content" android:text="复制群号" android:paddingStart="8.0dip" android:paddingEnd="8.0dip" />\n'
        '                                </LinearLayout>\n'
        '                            </LinearLayout>\n'
        '                            <LinearLayout android:orientation="vertical" android:background="@drawable/bg_qr_filecard" '
        'android:padding="10.0dip" android:layout_width="0.0dip" android:layout_height="wrap_content" android:layout_weight="1.0">\n'
        '                                <TextView android:textSize="11.0sp" android:textColor="#FFA3A3A3" '
        'android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="carlife 桌面群" />\n'
        '                                <LinearLayout android:gravity="center_vertical" android:orientation="horizontal" '
        'android:layout_width="fill_parent" android:layout_height="wrap_content" android:layout_marginTop="3.0dip">\n'
        '                                    <TextView android:textSize="15.0sp" android:textStyle="bold" android:textColor="#FFEDEDED" '
        'android:id="@id/tvFeedbackQQ" android:layout_width="0.0dip" android:layout_height="wrap_content" '
        'android:text="1138931481" android:layout_weight="1.0" />\n'
        '                                    <TextView android:textSize="12.0sp" android:textColor="#FFB8FF3D" '
        'android:id="@id/btnCopyQQ" android:paddingTop="4.0dip" android:paddingBottom="4.0dip" '
        'android:focusable="true" android:clickable="true" android:layout_width="wrap_content" '
        'android:layout_height="wrap_content" android:text="复制群号" android:paddingStart="8.0dip" android:paddingEnd="8.0dip" />\n'
        '                                </LinearLayout>\n'
        '                            </LinearLayout>\n'
        '                        </LinearLayout>\n'
        '                        <TextView android:textSize="11.0sp" android:textColor="#FFA3A3A3" '
        'android:layout_width="fill_parent" android:layout_height="wrap_content" android:layout_marginTop="10.0dip" '
        'android:text="反馈请附车机型号与截图" />\n'
        '                        <ImageView android:id="@id/ivFeedbackQr" android:visibility="gone" '
        'android:layout_width="0.0dip" android:layout_height="0.0dip" />\n'
        '                    </LinearLayout>'
    )
    t = t[:ma.start()] + new_about + t[ma.end():]

    # 4) 首页布局文案去掉「左侧列表」
    t = t.replace('滑动 / 左侧列表 / 简约（默认）', '滑动 / 简约（默认）')

    io.open(p, 'w', encoding='utf-8', newline='\n').write(t)
    print('  %s: moved rowBootStart, converted pageBoot cards -> list rows, simplified pageAbout' % rel)


def main():
    patch_one('res/layout/activity_settings.xml')
    patch_one('res/layout-v21/activity_settings.xml')


if __name__ == '__main__':
    main()
