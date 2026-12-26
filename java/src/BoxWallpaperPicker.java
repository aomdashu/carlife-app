import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.mukele.carlife.box.BoxBoot;
import com.mukele.carlife.box.BoxToast;
import com.mukele.carlife.box.BoxUi;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地壁纸选择器（自己实现的文件浏览）。
 *
 * 使用 ListView + BaseAdapter 复用行 + LruCache + 单后台线程异步解码缩略图，
 * 避免照片较多的目录（如 /sdcard/DCIM）在主线程全量解码导致卡死或 OOM。
 * 未授予存储读取权限时给出可点击授权入口。
 *
 * 存放位置：carlife_settings.box_wallpaper（绝对路径）。为空 = 用内置地形图。
 */
public final class BoxWallpaperPicker {

    private static final String PREFS = "carlife_settings";
    private static final String KEY = "box_wallpaper";
    private static final String[] IMAGE_EXT = {".jpg", ".jpeg", ".png", ".webp", ".bmp"};
    private static final int REQ_STORAGE_PERM = 0x5750;
    private static final int THUMB_CACHE_MAX_ITEMS = 64;

    private static final int TYPE_DIR = 0;
    private static final int TYPE_IMAGE = 1;
    private static final int TYPE_MESSAGE = 2;
    private static final int TYPE_REQUEST_PERM = 3;

    private static final class Entry {
        final int type;
        final File file;
        final String text;

        Entry(int type, File file, String text) {
            this.type = type;
            this.file = file;
            this.text = text;
        }
    }

    private BoxWallpaperPicker() {
    }

    public static void show(final Activity a) {
        final Context ui = BoxUi.scaled(a);
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = BoxUi.col(ui);
        box.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL_SOLID, BoxUi.RULE));
        box.setPadding(BoxUi.dp(ui, 22), BoxUi.dp(ui, 18), BoxUi.dp(ui, 22), BoxUi.dp(ui, 12));

        box.addView(BoxUi.eyebrow(ui, "// WALLPAPER", BoxUi.MUTED));
        TextView title = BoxUi.text(ui, "选择本地壁纸", 20f, BoxUi.INK, true);
        title.setPadding(0, BoxUi.dp(ui, 8), 0, 0);
        box.addView(title);

        final TextView pathView = BoxUi.text(ui, "", 10f, BoxUi.MUTED, false);
        pathView.setSingleLine(true);
        pathView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        pathView.setPadding(0, BoxUi.dp(ui, 6), 0, 0);
        box.addView(pathView);

        final List<Entry> entries = new ArrayList<Entry>();
        final LruCache<String, Bitmap> thumbCache = new LruCache<String, Bitmap>(THUMB_CACHE_MAX_ITEMS);
        final ExecutorService decoder = Executors.newSingleThreadExecutor();
        final Handler uiHandler = new Handler(Looper.getMainLooper());
        final boolean[] dismissed = new boolean[]{false};

        final BaseAdapter adapter = new BaseAdapter() {
            public int getCount() {
                return entries.size();
            }

            public Object getItem(int pos) {
                return entries.get(pos);
            }

            public long getItemId(int pos) {
                return pos;
            }

            public View getView(int pos, View convertView, ViewGroup parent) {
                Entry e = entries.get(pos);
                Holder h;
                if (convertView == null) {
                    LinearLayout wrap = BoxUi.col(ui);
                    LinearLayout row = BoxUi.row(ui);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(BoxUi.dp(ui, 6), BoxUi.dp(ui, 4), BoxUi.dp(ui, 8), BoxUi.dp(ui, 4));
                    row.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL, BoxUi.RULE));

                    ImageView thumb = new ImageView(ui);
                    thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    row.addView(thumb, BoxUi.lp(BoxUi.dp(ui, 40), BoxUi.dp(ui, 40)));

                    LinearLayout texts = BoxUi.col(ui);
                    TextView name = BoxUi.text(ui, "", 13f, BoxUi.INK, false);
                    name.setSingleLine(true);
                    name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                    texts.addView(name);
                    TextView meta = BoxUi.text(ui, "", 10f, BoxUi.MUTED, false);
                    texts.addView(meta);
                    LinearLayout.LayoutParams tlp = BoxUi.lp(0, -2, 1f);
                    tlp.leftMargin = BoxUi.dp(ui, 10);
                    row.addView(texts, tlp);

                    TextView arrow = BoxUi.text(ui, "\u203a", 18f, BoxUi.MUTED, false);
                    row.addView(arrow);

                    LinearLayout.LayoutParams rlp = BoxUi.lp(-1, BoxUi.dp(ui, 50));
                    rlp.bottomMargin = BoxUi.dp(ui, 6);
                    wrap.addView(row, rlp);

                    h = new Holder(row, thumb, name, meta, arrow, tlp);
                    wrap.setTag(h);
                    convertView = wrap;
                } else {
                    h = (Holder) convertView.getTag();
                }

                if (e.type == TYPE_IMAGE) {
                    final String path = e.file.getAbsolutePath();
                    h.row.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL, BoxUi.RULE));
                    h.thumb.setVisibility(View.VISIBLE);
                    h.thumb.setTag(path);
                    h.textLp.leftMargin = BoxUi.dp(ui, 10);
                    h.name.setText(e.file.getName());
                    h.name.setTextColor(BoxUi.INK);
                    h.meta.setVisibility(View.VISIBLE);
                    h.meta.setText((e.file.length() / 1024) + " KB");
                    h.arrow.setVisibility(View.VISIBLE);
                    h.arrow.setTextColor(BoxUi.MUTED);

                    Bitmap cached = thumbCache.get(path);
                    if (cached != null) {
                        h.thumb.setImageBitmap(cached);
                    } else {
                        h.thumb.setImageBitmap(null);
                        final ImageView iv = h.thumb;
                        decoder.execute(new Runnable() {
                            public void run() {
                                if (dismissed[0]) {
                                    return;
                                }
                                final Bitmap bmp = decodeThumb(path);
                                if (bmp == null) {
                                    return;
                                }
                                if (!dismissed[0]) {
                                    thumbCache.put(path, bmp);
                                }
                                uiHandler.post(new Runnable() {
                                    public void run() {
                                        if (!dismissed[0] && path.equals(iv.getTag())) {
                                            iv.setImageBitmap(bmp);
                                        }
                                    }
                                });
                            }
                        });
                    }
                } else if (e.type == TYPE_DIR) {
                    h.row.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL, BoxUi.RULE));
                    h.thumb.setVisibility(View.GONE);
                    h.thumb.setTag(null);
                    h.thumb.setImageBitmap(null);
                    h.textLp.leftMargin = BoxUi.dp(ui, 2);
                    h.name.setText("\u25b8 " + e.file.getName());
                    h.name.setTextColor(BoxUi.INK);
                    h.meta.setVisibility(View.GONE);
                    h.arrow.setVisibility(View.VISIBLE);
                    h.arrow.setTextColor(BoxUi.MUTED);
                } else if (e.type == TYPE_REQUEST_PERM) {
                    h.row.setBackgroundDrawable(BoxUi.panel(BoxUi.CHIP, BoxUi.SIGNAL));
                    h.thumb.setVisibility(View.GONE);
                    h.thumb.setTag(null);
                    h.thumb.setImageBitmap(null);
                    h.textLp.leftMargin = BoxUi.dp(ui, 2);
                    h.name.setText(e.text);
                    h.name.setTextColor(BoxUi.SIGNAL);
                    h.meta.setVisibility(View.GONE);
                    h.arrow.setVisibility(View.VISIBLE);
                    h.arrow.setTextColor(BoxUi.SIGNAL);
                } else {
                    h.row.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL_SOLID, 0));
                    h.thumb.setVisibility(View.GONE);
                    h.thumb.setTag(null);
                    h.thumb.setImageBitmap(null);
                    h.textLp.leftMargin = BoxUi.dp(ui, 2);
                    h.name.setText(e.text);
                    h.name.setTextColor(BoxUi.MUTED);
                    h.meta.setVisibility(View.GONE);
                    h.arrow.setVisibility(View.GONE);
                }
                return convertView;
            }
        };

        final ListView lv = new ListView(ui);
        lv.setDivider(null);
        lv.setDividerHeight(0);
        lv.setCacheColorHint(Color.TRANSPARENT);
        lv.setVerticalScrollBarEnabled(false);
        lv.setAdapter(adapter);
        LinearLayout.LayoutParams llp = BoxUi.lp(-1, 0, 1f);
        llp.topMargin = BoxUi.dp(ui, 10);
        box.addView(lv, llp);

        LinearLayout foot = BoxUi.row(ui);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        TextView up = BoxUi.link(ui, "\u2026上一级", BoxUi.MUTED);
        foot.addView(up);
        View grow = new View(ui);
        foot.addView(grow, BoxUi.lp(0, 1, 1f));
        TextView builtin = BoxUi.link(ui, "用内置地形图", BoxUi.SIGNAL);
        builtin.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                a.getSharedPreferences(PREFS, 0).edit().remove(KEY).apply();
                Extras.refreshBackdrop(a);
                d.dismiss();
                BoxToast.show(a, "已恢复内置背景");
            }
        });
        foot.addView(builtin);
        box.addView(foot, BoxUi.lp(-1, -2));

        final File[] current = {firstExisting()};
        up.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                File parent = current[0] == null ? null : current[0].getParentFile();
                if (parent != null && parent.exists()) {
                    current[0] = parent;
                    fill(a, entries, adapter, pathView, current[0]);
                } else {
                    BoxToast.show(a, "已经是最上层目录");
                }
            }
        });

        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                if (pos < 0 || pos >= entries.size()) {
                    return;
                }
                Entry e = entries.get(pos);
                if (e.type == TYPE_DIR) {
                    current[0] = e.file;
                    fill(a, entries, adapter, pathView, current[0]);
                } else if (e.type == TYPE_IMAGE) {
                    a.getSharedPreferences(PREFS, 0).edit()
                            .putString(KEY, e.file.getAbsolutePath()).apply();
                    Extras.refreshBackdrop(a);
                    d.dismiss();
                    BoxToast.show(a, "壁纸已换成 " + e.file.getName());
                } else if (e.type == TYPE_REQUEST_PERM) {
                    requestStoragePermission(a);
                    d.dismiss();
                }
            }
        });

        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface dialog) {
                dismissed[0] = true;
                decoder.shutdownNow();
                thumbCache.evictAll();
            }
        });

        fill(a, entries, adapter, pathView, current[0]);

        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Math.min(BoxUi.dp(ui, 640), (int) (BoxUi.screenWidthPx(a) * 0.88f));
            lp.height = Math.min(BoxUi.dp(ui, 430), (int) (BoxUi.screenHeightPx(a) * 0.90f));
            w.setAttributes(lp);
        }
        BoxUi.fullscreen(d);
        d.show();
    }

    private static final class Holder {
        final LinearLayout row;
        final ImageView thumb;
        final TextView name;
        final TextView meta;
        final TextView arrow;
        final LinearLayout.LayoutParams textLp;

        Holder(LinearLayout row, ImageView thumb, TextView name, TextView meta,
               TextView arrow, LinearLayout.LayoutParams textLp) {
            this.row = row;
            this.thumb = thumb;
            this.name = name;
            this.meta = meta;
            this.arrow = arrow;
            this.textLp = textLp;
        }
    }

    private static String storagePermission() {
        return Build.VERSION.SDK_INT >= 33
                ? "android.permission.READ_MEDIA_IMAGES"
                : "android.permission.READ_EXTERNAL_STORAGE";
    }

    private static boolean hasStoragePermission(Activity a) {
        if (Build.VERSION.SDK_INT < 23) {
            return true;
        }
        try {
            return a.checkSelfPermission(storagePermission()) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return true;
        }
    }

    private static void requestStoragePermission(Activity a) {
        if (Build.VERSION.SDK_INT < 23) {
            return;
        }
        try {
            BoxBoot.markSystemJump();
            a.requestPermissions(new String[]{storagePermission()}, REQ_STORAGE_PERM);
        } catch (Throwable t) {
            BoxToast.show(a, "无法发起权限请求，请在系统设置中授权存储");
        }
    }

    /** 车机上图片一般在这几个位置，第一个存在的就当起始目录。 */
    private static File firstExisting() {
        String[] dirs = {"/sdcard/Pictures", "/sdcard/DCIM", "/sdcard/Download", "/sdcard"};
        for (String p : dirs) {
            File f = new File(p);
            if (f.exists() && f.isDirectory()) {
                return f;
            }
        }
        return new File("/");
    }

    private static void fill(Activity a, List<Entry> entries, BaseAdapter adapter,
                             TextView pathView, File dir) {
        entries.clear();
        if (dir == null) {
            pathView.setText("（无法访问车机存储）");
            adapter.notifyDataSetChanged();
            return;
        }
        pathView.setText(dir.getAbsolutePath());

        File[] files;
        try {
            files = dir.listFiles();
        } catch (Throwable t) {
            files = null;
        }
        if (files == null) {
            if (Build.VERSION.SDK_INT >= 23 && !hasStoragePermission(a)) {
                pathView.setText(dir.getAbsolutePath() + "（缺少存储读取权限）");
                entries.add(new Entry(TYPE_REQUEST_PERM, null, "未授予存储读取权限 · 点此授权 \u203a"));
            } else {
                pathView.setText(dir.getAbsolutePath() + "（无权限读取）");
                entries.add(new Entry(TYPE_MESSAGE, null, "无法读取此目录，请返回上一级或检查系统权限"));
            }
            adapter.notifyDataSetChanged();
            return;
        }

        List<File> dirs = new ArrayList<File>();
        List<File> images = new ArrayList<File>();
        for (File f : files) {
            if (f.isDirectory() && !f.getName().startsWith(".")) {
                dirs.add(f);
            } else if (isImage(f)) {
                images.add(f);
            }
        }
        File[] dirArr = dirs.toArray(new File[0]);
        Arrays.sort(dirArr, new Comparator<File>() {
            public int compare(File x, File y) {
                return x.getName().compareToIgnoreCase(y.getName());
            }
        });
        File[] imgArr = images.toArray(new File[0]);
        Arrays.sort(imgArr, new Comparator<File>() {
            public int compare(File x, File y) {
                return Long.valueOf(y.lastModified()).compareTo(x.lastModified());
            }
        });

        if (dirArr.length == 0 && imgArr.length == 0) {
            entries.add(new Entry(TYPE_MESSAGE, null, "这个目录里没有图片，去上一级看看"));
            adapter.notifyDataSetChanged();
            return;
        }

        for (File sub : dirArr) {
            entries.add(new Entry(TYPE_DIR, sub, null));
        }
        for (File img : imgArr) {
            entries.add(new Entry(TYPE_IMAGE, img, null));
        }
        adapter.notifyDataSetChanged();
    }

    private static boolean isImage(File f) {
        if (!f.isFile()) {
            return false;
        }
        String n = f.getName().toLowerCase();
        for (String ext : IMAGE_EXT) {
            if (n.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    /** 列表里的缩略图：只解 48dp 需要的尺寸，2G 机器上不能整张读。 */
    private static Bitmap decodeThumb(String path) {
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, probe);
            if (probe.outWidth <= 0) {
                return null;
            }
            int sample = 1;
            while (probe.outWidth / sample > 160) {
                sample *= 2;
            }
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opt);
        } catch (Throwable t) {
            return null;
        }
    }
}
