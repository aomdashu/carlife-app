package com.mukele.carlife.box;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 卡片对应的应用怎么启动、以及"启动前把别的投屏应用停掉"。
 *
 * 互斥这部分是从 carbox（启动盒子）合并过来的核心行为：
 * CarLife / CarPlay / HiCar 这类投屏端会抢 USB 与音频通道，同时跑着必然有一个连不上。
 * 盒子原来的做法是卡片里配置 stopPkgs；这里简化成"启动 A 就停掉其他所有已加卡片的包"，
 * 因为在本项目里卡片集合本身就是互斥集合，不需要再让用户手填包名。
 *
 * am force-stop 其他包在非 root 车机上会被拒（返回 "Security exception"），
 * 所以统一走 Result 返回给 UI，让用户看到"已停止 X"或"无权限，未停止"，而不是静默失败。
 */
public final class BoxLaunch {

    private static final String TAG = "CarLifeBox";
    private static final String LOG = "box_launch.log";

    private static volatile java.util.Set<String> runningPkgs = java.util.Collections.emptySet();
    private static volatile String runningSig = "";
    private static volatile boolean probing = false;
    private static volatile long lastProbeAt = 0L;

    public static final class Result {
        public final boolean ok;
        /** 提示文案；stopOthers 阶段会补一句"无权限停其他应用"，所以不能是 final。 */
        public String message;
        public final List<String> stopped = new ArrayList<String>();

        Result(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    private BoxLaunch() {
    }

    public static Result launch(Activity a, BoxCard card) {
        if (card == null || !card.isValid()) {
            return new Result(false, "卡片没有绑定应用");
        }
        if (!BoxIcons.installed(a, card.pkg)) {
            return new Result(false, "未安装：" + card.pkg);
        }

        Result stopped = stopOthers(a, card);

        Intent intent = null;
        if (!TextUtils.isEmpty(card.activity)) {
            try {
                intent = new Intent(Intent.ACTION_MAIN);
                intent.addCategory(Intent.CATEGORY_LAUNCHER);
                intent.setClassName(card.pkg, card.activity);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                a.startActivity(intent);
            } catch (Exception e) {
                Log.w(TAG, "explicit activity failed: " + card.activity, e);
                intent = null;
            }
        }
        if (intent == null) {
            intent = a.getPackageManager().getLaunchIntentForPackage(card.pkg);
            if (intent == null) {
                return new Result(false, "找不到启动入口：" + card.pkg);
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            a.startActivity(intent);
        }

        String msg = "已启动 " + BoxIcons.label(a, a.getPackageManager(), card.pkg);
        if (!stopped.stopped.isEmpty()) {
            msg = msg + " · 已停止 " + join(stopped.stopped);
        } else if (stopped.message != null) {
            msg = msg + " · " + stopped.message;
        }
        log(a, msg);
        Result r = new Result(true, msg);
        r.stopped.addAll(stopped.stopped);
        return r;
    }

    /** 停掉除目标外的所有已加卡片（enabled 与否都算，避免隐藏卡继续占通道）。 */
    private static Result stopOthers(Activity a, BoxCard target) {
        Result r = new Result(true, null);
        List<BoxCard> all = BoxStore.load(a);
        boolean denied = false;
        for (int i = 0; i < all.size(); i++) {
            BoxCard c = all.get(i);
            if (c == null || c.pkg.equals(target.pkg)) {
                continue;
            }
            if (!isRunning(c.pkg)) {
                continue;
            }
            String out = exec("am force-stop " + c.pkg);
            if (isDenied(out)) {
                denied = true;
                continue;
            }
            r.stopped.add(BoxIcons.label(a, a.getPackageManager(), c.pkg));
        }
        if (denied && r.stopped.isEmpty()) {
            r.message = "无权限停止其他应用";
        }
        return r;
    }

    private static boolean isDenied(String out) {
        if (out == null) {
            return false;
        }
        String s = out.toLowerCase();
        return s.contains("security") || s.contains("permission") || s.contains("denied");
    }

    public static boolean isRunningCached(String pkg) {
        return pkg != null && runningPkgs.contains(pkg);
    }

    public static String runningSignature() {
        return runningSig;
    }

    /**
     * 异步刷新运行中包名缓存：UI 主线程渲染不再 fork sh -c pidof。
     * 节流 >= 2500ms，状态变化才回调 UI 线程重画。
     */
    public static void refreshRunningAsync(final Activity a, final Runnable onChanged) {
        if (a == null || a.isFinishing()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (probing || now - lastProbeAt < 2500L) {
            return;
        }
        probing = true;
        lastProbeAt = now;
        final List<BoxCard> visible = BoxStore.visible(a);
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    java.util.TreeSet<String> next = new java.util.TreeSet<String>();
                    for (int i = 0; i < visible.size(); i++) {
                        String pkg = visible.get(i).pkg;
                        if (isRunning(pkg)) {
                            next.add(pkg);
                        }
                    }
                    StringBuilder sb = new StringBuilder();
                    for (String p : next) {
                        sb.append(p).append(',');
                    }
                    String sig = sb.toString();
                    boolean changed = !sig.equals(runningSig);
                    runningPkgs = next;
                    runningSig = sig;
                    if (changed && onChanged != null && !a.isFinishing()) {
                        a.runOnUiThread(onChanged);
                    }
                } catch (Throwable ignored) {
                } finally {
                    probing = false;
                }
            }
        }, "box-running-probe");
        t.setDaemon(true);
        t.start();
    }

    public static boolean isRunning(String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return false;
        }
        String out = exec("pidof " + pkg);
        return out != null && out.trim().length() > 0;
    }

    /**
     * 跑一条 shell 命令并把输出读回来。
     * 这里阻塞读到 EOF（进程结束后自然 EOF），命令都是 pidof / am force-stop，正常几十毫秒；
     * 早先用 available() 轮询到 1.2s 截止，等于在 UI 线程空转，车机上更容易被系统判成无响应。
     */
    private static String exec(String cmd) {
        Process p = null;
        java.io.InputStream in = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", cmd});
            in = p.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[512];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 4096) {
                    break;
                }
            }
            try {
                p.waitFor();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            return bos.toString("UTF-8");
        } catch (Exception e) {
            return "";
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) {}
            }
            if (p != null) {
                try { p.getErrorStream().close(); } catch (Throwable ignored) {}
                try { p.getOutputStream().close(); } catch (Throwable ignored) {}
                p.destroy();
            }
        }
    }

    private static String join(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append("、");
            }
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    /** 启动记录：只留最近 3 份、每份 <= 64KB，车机存储小，不无限增长。 */
    private static void log(Context ctx, String line) {
        try {
            File f = new File(ctx.getFilesDir(), LOG);
            FileOutputStream fos = new FileOutputStream(f, true);
            fos.write((System.currentTimeMillis() + " " + line + "\n").getBytes("UTF-8"));
            fos.close();
            if (f.length() > 64 * 1024) {
                File bak = new File(ctx.getFilesDir(), LOG + "." + (System.currentTimeMillis() / 1000L));
                f.renameTo(bak);
                File[] logs = ctx.getFilesDir().listFiles(new java.io.FilenameFilter() {
                    public boolean accept(File dir, String name) {
                        return name.startsWith(LOG + ".");
                    }
                });
                if (logs != null && logs.length > 3) {
                    java.util.Arrays.sort(logs, new java.util.Comparator<File>() {
                        public int compare(File x, File y) {
                            return x.lastModified() < y.lastModified() ? 1 : (x.lastModified() == y.lastModified() ? 0 : -1);
                        }
                    });
                    for (int i = 3; i < logs.length; i++) {
                        logs[i].delete();
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }
}
