# -*- coding: utf-8 -*-
"""有线 USB AOA 握手提速与误杀修复（幂等 + 锚点强断言）。

改动范围（仅修改构建产物 proj/smali，不动 base/）：
  1. te.smali：AOA 存活判断补齐 AUTHENTICATING(e)/REGISTERING(f)/NEGOTIATING(g)，消除 5s 误杀。
  2. f2.smali：本地桥接 ServerSocket 改走 AoaFast.createReusableServer（SO_REUSEADDR）并在 bind 后 countDown。
  3. le.smali：等 6 个本地端口 bind 就绪（上限 1500ms）后再置 LinkService.U=true 并通知状态变化。
  4. n4.smali：AoaUsbIn 首帧热身超时盲睡 200ms -> 20ms，重试上限 15 -> 30（保持 5000ms 总窗）。
  5. LinkService.smali：cable 模式等待 U 的轮询 500ms -> 100ms。
  6. c0.smali：
     - AoaSupervisor 扫描退避 [1s,2s,5s,10s,10s] -> [1s,1s,2s,2s,2s]；
     - a() 自动授权等待 800ms -> 200ms，内部与外层轮询 100ms/200ms -> 50ms；
     - m() 已处于 AOA 模式但无权限时补 d()/j() 授权分支，避免直接 openDevice 失败；
     - 0x33 getProtocol 的 controlTransfer 超时 0 -> 1000ms，避免非 AOA 设备卡死 EP0。
"""
import io
import os
import re
import sys

PROJ = sys.argv[1] if len(sys.argv) > 1 else 'proj'


def read(rel):
    p = os.path.join(PROJ, rel)
    return p, io.open(p, encoding='utf-8').read()


def write(p, text):
    io.open(p, 'w', encoding='utf-8', newline='\n').write(text)


def patch_te():
    p, t = read('smali/te.smali')
    target = (
        '    sget-object v1, Lxj;->d:Lxj;\n\n'
        '    .line 14\n'
        '    .line 15\n'
        '    if-eq v0, v1, :cond_2\n\n'
        '    .line 16\n'
        '    .line 17\n'
        '    sget-object v1, Lxj;->h:Lxj;\n\n'
        '    .line 18\n'
        '    .line 19\n'
        '    if-ne v0, v1, :cond_1'
    )
    repl = (
        '    sget-object v1, Lxj;->d:Lxj;\n\n'
        '    if-eq v0, v1, :cond_2\n\n'
        '    sget-object v1, Lxj;->e:Lxj;\n\n'
        '    if-eq v0, v1, :cond_2\n\n'
        '    sget-object v1, Lxj;->f:Lxj;\n\n'
        '    if-eq v0, v1, :cond_2\n\n'
        '    sget-object v1, Lxj;->g:Lxj;\n\n'
        '    if-eq v0, v1, :cond_2\n\n'
        '    sget-object v1, Lxj;->h:Lxj;\n\n'
        '    if-ne v0, v1, :cond_1'
    )
    if t.count(target) != 1:
        raise SystemExit('!! te.smali alive-state anchor not found')
    write(p, t.replace(target, repl, 1))
    print('  te.smali: include AUTHENTICATING/REGISTERING/NEGOTIATING as alive')


def patch_f2():
    p, t = read('smali/f2.smali')
    t1 = (
        '    new-instance v5, Ljava/net/ServerSocket;\n\n'
        '    .line 33\n'
        '    .line 34\n'
        '    const-string v6, "127.0.0.1"\n\n'
        '    .line 35\n'
        '    .line 36\n'
        '    invoke-static {v6}, Ljava/net/InetAddress;->getByName(Ljava/lang/String;)Ljava/net/InetAddress;\n\n'
        '    .line 37\n'
        '    .line 38\n'
        '    .line 39\n'
        '    move-result-object v6\n\n'
        '    .line 40\n'
        '    const/4 v7, 0x1\n\n'
        '    .line 41\n'
        '    invoke-direct {v5, v2, v7, v6}, Ljava/net/ServerSocket;-><init>(IILjava/net/InetAddress;)V'
    )
    r1 = (
        '    const-string v6, "127.0.0.1"\n\n'
        '    invoke-static {v6}, Ljava/net/InetAddress;->getByName(Ljava/lang/String;)Ljava/net/InetAddress;\n\n'
        '    move-result-object v6\n\n'
        '    const/4 v7, 0x1\n\n'
        '    invoke-static {v2, v7, v6}, Lcom/mukele/carlife/box/AoaFast;->createReusableServer(IILjava/net/InetAddress;)Ljava/net/ServerSocket;\n\n'
        '    move-result-object v5'
    )
    if t.count(t1) != 1:
        raise SystemExit('!! f2.smali ServerSocket anchor not found')
    t = t.replace(t1, r1, 1)

    t2 = (
        '    iget-object v8, v0, Lz;->k:Ljava/util/HashMap;\n\n'
        '    .line 57\n'
        '    .line 58\n'
        '    invoke-virtual {v8, v6, v5}, Ljava/util/HashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;\n'
        '    :try_end_2\n'
        '    .catchall {:try_start_2 .. :try_end_2} :catchall_3\n\n'
        '    .line 59\n'
        '    .line 60\n'
        '    .line 61\n'
        '    :try_start_3\n'
        '    monitor-exit v4'
    )
    r2 = (
        '    iget-object v8, v0, Lz;->k:Ljava/util/HashMap;\n\n'
        '    .line 57\n'
        '    .line 58\n'
        '    invoke-virtual {v8, v6, v5}, Ljava/util/HashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;\n'
        '    :try_end_2\n'
        '    .catchall {:try_start_2 .. :try_end_2} :catchall_3\n\n'
        '    .line 59\n'
        '    .line 60\n'
        '    .line 61\n'
        '    :try_start_3\n'
        '    monitor-exit v4\n\n'
        '    invoke-static {v0}, Lcom/mukele/carlife/box/AoaFast;->markBound(Ljava/lang/Object;)V'
    )
    if t.count(t2) != 1:
        raise SystemExit('!! f2.smali markBound anchor not found')
    t = t.replace(t2, r2, 1)
    write(p, t)
    print('  f2.smali: SO_REUSEADDR ServerSocket + markBound')


def patch_le():
    p, t = read('smali/le.smali')
    # 1) 延后置 U=true，先启动 6 个本地端口并等待 bind 完成
    t1 = (
        '    const/4 v2, 0x1\n\n'
        '    .line 74\n'
        '    iput-boolean v2, v0, Lcom/mukele/carlife/net/LinkService;->U:Z\n'
    )
    r1 = '    const/4 v2, 0x1\n\n'
    if t.count(t1) != 1:
        raise SystemExit('!! le.smali U=true anchor not found')
    t = t.replace(t1, r1, 1)

    # 2) 启动 6 线程前 prepare(bridge, 6)
    t2 = (
        '    sget-object v0, Lz;->l:Ljava/util/Map;\n\n'
        '    .line 135\n'
        '    .line 136\n'
        '    invoke-interface {v0}, Ljava/util/Map;->entrySet()Ljava/util/Set;'
    )
    r2 = (
        '    const/4 v5, 0x6\n\n'
        '    invoke-static {v4, v5}, Lcom/mukele/carlife/box/AoaFast;->prepare(Ljava/lang/Object;I)V\n\n'
        '    sget-object v0, Lz;->l:Ljava/util/Map;\n\n'
        '    .line 135\n'
        '    .line 136\n'
        '    invoke-interface {v0}, Ljava/util/Map;->entrySet()Ljava/util/Set;'
    )
    if t.count(t2) != 1:
        raise SystemExit('!! le.smali prepare anchor not found')
    t = t.replace(t2, r2, 1)

    # 3) 等 bind 就绪（上限 1500ms）后置 U=true 并通知 LinkService.i()
    t3 = (
        '    iput-object v4, v3, Lcom/mukele/carlife/net/LinkService;->T:Lz;\n\n'
        '    .line 262\n'
        '    .line 263\n'
        '    iget-object v0, v1, Lle;->a:Lcom/mukele/carlife/net/LinkService;\n\n'
        '    .line 264\n'
        '    .line 265\n'
        '    invoke-virtual {v0}, Lcom/mukele/carlife/net/LinkService;->i()V'
    )
    r3 = (
        '    iput-object v4, v3, Lcom/mukele/carlife/net/LinkService;->T:Lz;\n\n'
        '    const-wide/16 v5, 0x5dc\n\n'
        '    invoke-static {v4, v5, v6}, Lcom/mukele/carlife/box/AoaFast;->awaitBound(Ljava/lang/Object;J)V\n\n'
        '    .line 262\n'
        '    .line 263\n'
        '    iget-object v0, v1, Lle;->a:Lcom/mukele/carlife/net/LinkService;\n\n'
        '    const/4 v2, 0x1\n\n'
        '    iput-boolean v2, v0, Lcom/mukele/carlife/net/LinkService;->U:Z\n\n'
        '    .line 264\n'
        '    .line 265\n'
        '    invoke-virtual {v0}, Lcom/mukele/carlife/net/LinkService;->i()V'
    )
    if t.count(t3) != 1:
        raise SystemExit('!! le.smali awaitBound anchor not found')
    t = t.replace(t3, r3, 1)
    write(p, t)
    print('  le.smali: wait for 6 local sockets bound before U=true')


def patch_n4():
    p, t = read('smali/n4.smali')
    # AoaUsbIn warmup: 15->30 retries, 200ms->20ms sleep (total window still capped at 5000ms)
    t1 = (
        '    const/16 v0, 0xf\n\n'
        '    .line 60\n'
        '    .line 61\n'
        '    const-wide/16 v15, 0xc8'
    )
    r1 = (
        '    const/16 v0, 0x1e\n\n'
        '    .line 60\n'
        '    .line 61\n'
        '    const-wide/16 v15, 0x14'
    )
    if t.count(t1) != 1:
        raise SystemExit('!! n4.smali warmup sleep anchor not found')
    t = t.replace(t1, r1, 1)
    t = t.replace('const-string v5, "/15"', 'const-string v5, "/30"', 1)
    write(p, t)
    print('  n4.smali: AoaUsbIn warmup sleep 200ms -> 20ms (max retries 15 -> 30)')


def patch_link_service():
    p, t = read('smali/com/mukele/carlife/net/LinkService.smali')
    t1 = (
        '    const-string v1, "\\u7b49\\u5f85 USB \\u6709\\u7ebf\\u8fde\\u63a5\\u2026"\n\n'
        '    .line 134\n'
        '    .line 135\n'
        '    invoke-virtual {v0, v1}, Lcom/mukele/carlife/net/LinkService;->M(Ljava/lang/String;)V\n\n'
        '    .line 136\n'
        '    .line 137\n'
        '    .line 138\n'
        '    iput-object v0, v2, Lcom/mukele/carlife/net/a;->L$0:Ljava/lang/Object;\n\n'
        '    .line 139\n'
        '    .line 140\n'
        '    iput v13, v2, Lcom/mukele/carlife/net/a;->label:I\n\n'
        '    .line 141\n'
        '    .line 142\n'
        '    const-wide/16 v4, 0x1f4'
    )
    r1 = t1.replace('0x1f4', '0x64')
    if t.count(t1) != 1:
        raise SystemExit('!! LinkService.smali cable poll anchor not found')
    write(p, t.replace(t1, r1, 1))
    print('  LinkService.smali: cable wait poll 500ms -> 100ms')


def patch_c0():
    p, t = read('smali/c0.smali')
    # 1) AoaSupervisor 退避数组 [1000, 2000, 5000, 10000, 10000] -> [1000, 1000, 2000, 2000, 2000]
    t1 = (
        '    :array_0\n'
        '    .array-data 8\n'
        '        0x3e8\n'
        '        0x7d0\n'
        '        0x1388\n'
        '        0x2710\n'
        '        0x2710\n'
        '    .end array-data'
    )
    r1 = (
        '    :array_0\n'
        '    .array-data 8\n'
        '        0x3e8\n'
        '        0x3e8\n'
        '        0x7d0\n'
        '        0x7d0\n'
        '        0x7d0\n'
        '    .end array-data'
    )
    if t.count(t1) != 1:
        raise SystemExit('!! c0.smali backoff array anchor not found')
    t = t.replace(t1, r1, 1)

    # 2) c0.a(): auto-grant wait 800ms -> 200ms, inner poll 100ms -> 50ms, outer poll 200ms -> 50ms
    t2 = '    const-wide/16 v11, 0x320'
    if t.count(t2) != 1:
        raise SystemExit('!! c0.smali 800ms wait anchor not found')
    t = t.replace(t2, '    const-wide/16 v11, 0xc8', 1)

    t3 = '    const-wide/16 v11, 0x64'
    if t.count(t3) != 1:
        raise SystemExit('!! c0.smali 100ms sleep anchor not found')
    t = t.replace(t3, '    const-wide/16 v11, 0x32', 1)

    t4 = (
        '    :cond_13\n'
        '    const-wide/16 v3, 0xc8'
    )
    if t.count(t4) != 1:
        raise SystemExit('!! c0.smali 200ms poll anchor not found')
    t = t.replace(t4, '    :cond_13\n    const-wide/16 v3, 0x32', 1)

    # 3) c0.m(): already-AOA device check permission before open
    t5 = (
        '    invoke-static {p1}, Lc0;->g(Landroid/hardware/usb/UsbDevice;)Z\n\n'
        '    .line 147\n'
        '    .line 148\n'
        '    .line 149\n'
        '    move-result v2\n\n'
        '    .line 150\n'
        '    if-eqz v2, :cond_6\n\n'
        '    .line 151\n'
        '    .line 152\n'
        '    invoke-virtual {p0, p1}, Lc0;->h(Landroid/hardware/usb/UsbDevice;)V\n\n'
        '    .line 153\n'
        '    .line 154\n'
        '    .line 155\n'
        '    return-void'
    )
    r5 = (
        '    invoke-static {p1}, Lc0;->g(Landroid/hardware/usb/UsbDevice;)Z\n\n'
        '    move-result v2\n\n'
        '    if-eqz v2, :cond_6\n\n'
        '    invoke-virtual {p0}, Lc0;->c()Landroid/hardware/usb/UsbManager;\n\n'
        '    move-result-object v2\n\n'
        '    invoke-virtual {v2, p1}, Landroid/hardware/usb/UsbManager;->hasPermission(Landroid/hardware/usb/UsbDevice;)Z\n\n'
        '    move-result v2\n\n'
        '    if-nez v2, :cond_aoa_open\n\n'
        '    invoke-virtual {p0, p1}, Lc0;->d(Landroid/hardware/usb/UsbDevice;)Z\n\n'
        '    move-result v2\n\n'
        '    if-nez v2, :cond_aoa_open\n\n'
        '    invoke-virtual {p0, p1}, Lc0;->j(Landroid/hardware/usb/UsbDevice;)V\n\n'
        '    return-void\n\n'
        '    :cond_aoa_open\n'
        '    invoke-virtual {p0, p1}, Lc0;->h(Landroid/hardware/usb/UsbDevice;)V\n\n'
        '    return-void'
    )
    if t.count(t5) != 1:
        raise SystemExit('!! c0.smali already-AOA permission anchor not found')
    t = t.replace(t5, r5, 1)

    # 4) 0x33 getProtocol controlTransfer timeout 0 -> 1000ms (0x3e8)
    t6 = (
        '    const/16 v6, 0x33\n\n'
        '    .line 54\n'
        '    .line 55\n'
        '    const/4 v7, 0x0\n\n'
        '    .line 56\n'
        '    const/4 v8, 0x0\n\n'
        '    .line 57\n'
        '    const/4 v10, 0x2\n\n'
        '    .line 58\n'
        '    const/4 v11, 0x0'
    )
    if t.count(t6) != 1:
        raise SystemExit('!! c0.smali 0x33 timeout anchor not found')
    t = t.replace(t6, t6.replace('const/4 v11, 0x0', 'const/16 v11, 0x3e8'), 1)

    # 5) c0.j(): requestPermission cooldown 8s (0x1f40) -> 25s (0x61a8)，避免重枚举或等待授权期间反复弹窗
    t7 = '    const-wide/16 v4, 0x1f40'
    if t.count(t7) != 1:
        raise SystemExit('!! c0.smali requestPermission cooldown anchor not found')
    t = t.replace(t7, '    const-wide/16 v4, 0x61a8', 1)

    write(p, t)
    print('  c0.smali: backoff cap 2s, wait 200ms, poll 50ms, AOA permission check, 0x33 timeout 1s, perm cooldown 25s')


def main():
    patch_te()
    patch_f2()
    patch_le()
    patch_n4()
    patch_link_service()
    patch_c0()
    print('  AOA handshake patches applied OK')


if __name__ == '__main__':
    main()
