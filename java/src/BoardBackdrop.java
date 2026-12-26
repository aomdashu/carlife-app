import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.view.View;

/**
 * 首页背景：深色地形等高线（离线渲染的位图），跟着连接模式左右平移。
 *
 * 三条约束：
 * 1) 不要动画。这里没有任何定时器/重绘循环，图案是静止的；唯一的变化来自由模式切换引起的平移。
 * 2) 切换模式 → 背景左右位移。图宽 1600、屏宽 1280，留了 320px 余量，
 *    三档位移 -160 / 0 / +160，窗口始终落在图内，不会露边。
 * 3) 2G 车机：位图只解一次（1280x720 级别约 4.6MB），draw 里零分配，没有 onDraw 逻辑。
 *
 * 位移来源：carlife_settings 里的 connection_mode（wifi / cable / p2p），
 * 由 Extras 在三个模式按钮的触摸抬起后重读一次，所以点击与位移是同一帧的结果，不靠动画过渡。
 */
public class BoardBackdrop extends Drawable {

    private static final int SHIFT = 160;

    private final Context ctx;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint rule = new Paint();
    private final Rect src = new Rect();
    private final Rect dst = new Rect();
    private Bitmap map;
    /** true = 用户自己选的本地壁纸（不做模式位移，也不再随连接方式平移） */
    private boolean custom;

    private int w, h;
    private int shift = Integer.MIN_VALUE;
    private java.lang.ref.WeakReference<View> hostRef;

    public BoardBackdrop(Context context) {
        this.ctx = context.getApplicationContext();
        loadBitmap();
        // 深色底上，刻度与眉标必须用浅色，否则整条信息读不出来
        rule.setColor(0x59E8EEF4);
        rule.setStyle(Paint.Style.STROKE);
        rule.setStrokeWidth(1f);
        applyModeFromPrefs();
    }

    public void setHost(View v) {
        hostRef = v == null ? null : new java.lang.ref.WeakReference<View>(v);
    }

    private View getHost() {
        return hostRef == null ? null : hostRef.get();
    }

    /**
     * 重新选图后调用：解新图、重置边界、通知重绘。
     * 用户没选过就用内置地形图（carlife_settings.box_wallpaper 为空）。
     */
    public void reload() {
        loadBitmap();
        shift = Integer.MIN_VALUE;
        View hView = getHost();
        if (hView != null) {
            onBoundsChange(new Rect(0, 0, hView.getWidth(), hView.getHeight()));
        }
        applyModeFromPrefs();
        invalidateSelf();
    }

    private void loadBitmap() {
        String path = "";
        try {
            android.content.SharedPreferences sp =
                    ctx.getSharedPreferences("carlife_settings", Context.MODE_PRIVATE);
            path = sp.getString("box_wallpaper", "");
            if (path == null || path.length() == 0) {
                path = sp.getString("wallpaper_path", "");
            }
        } catch (Throwable ignored) {
        }
        Bitmap bm = null;
        if (path != null && path.length() > 0) {
            bm = decodeFile(path);
        }
        custom = bm != null;
        if (bm == null) {
            int id = ctx.getResources().getIdentifier("terrain_map", "drawable", ctx.getPackageName());
            bm = (id == 0) ? null : BitmapFactory.decodeResource(ctx.getResources(), id);
        }
        map = bm;
        src.set(0, 0, 0, 0);
        if (map != null) {
            src.set(0, 0, map.getWidth(), map.getHeight());
        }
    }

    /** 大图先采样，2G 车机不能整张原图进内存（一张 4000px 的照片就是 60MB）。 */
    private Bitmap decodeFile(String path) {
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, probe);
            if (probe.outWidth <= 0) {
                return null;
            }
            int sample = 1;
            while (probe.outWidth / sample > 2400) {
                sample *= 2;
            }
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opt);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 读当前连接方式，算好横向位移（不做过渡动画，切换即到位）；被代码覆盖的话把背景挂回来。 */
    public void applyModeFromPrefs() {
        String mode;
        try {
            mode = ctx.getSharedPreferences("carlife_settings", Context.MODE_PRIVATE)
                    .getString("connection_mode", "wifi");
        } catch (Throwable t) {
            mode = "wifi";
        }
        View host = getHost();
        if (custom) {
            // 用户自己的照片：不挪（挪了会切掉构图），也不重设背景
            if (shift != 0) {
                shift = 0;
                if (host != null) {
                    Extras.tintIcons(host, 0xFFE8EEF4);
                }
            }
            if (host != null && host.getBackground() != this) {
                host.setBackgroundDrawable(this);
            }
            invalidateSelf();
            return;
        }
        // 图比屏宽多 320px，只能往左平移，否则左侧会露出图外的黑边
        int target;
        if ("wifi".equals(mode)) {
            target = -SHIFT * 2;
        } else if ("cable".equals(mode)) {
            target = -SHIFT;
        } else {
            target = 0;
        }
        boolean bgReplaced = (host != null && host.getBackground() != this);
        if (target == shift && !bgReplaced) {
            return;
        }
        Log.i("CarLifeExtras", "backdrop mode=" + mode + " shift=" + target);
        shift = target;
        if (host != null) {
            Extras.tintIcons(host, 0xFFE8EEF4);
        }
        if (bgReplaced) {
            // 切换连接模式时代码会重设 statusPanel 背景，我们这层会被顶掉，这里挂回来
            Log.i("CarLifeExtras", "backdrop reattached");
            host.setBackgroundDrawable(this);
        }
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(Rect r) {
        w = r.width();
        h = r.height();
    }

    @Override
    public void draw(Canvas canvas) {
        if (w <= 0 || h <= 0) return;

        if (map != null) {
            float scale = Math.max(w / (float) map.getWidth(), h / (float) map.getHeight());
            int dw = Math.round(map.getWidth() * scale);
            int dh = Math.round(map.getHeight() * scale);
            int maxLeft = 0;
            int minLeft = w - dw;
            int x = shift;
            if (x > maxLeft) x = maxLeft;
            if (x < minLeft) x = minLeft;
            int y = (h - dh) / 2;
            dst.set(x, y, x + dw, y + dh);
            canvas.drawBitmap(map, src, dst, paint);
            // 暗色遮罩保证前景文字在任意壁纸下清晰可读
            canvas.drawColor(custom ? 0x6E0B0E11 : 0x22000000);
        } else {
            canvas.drawColor(0xFF07090B);
        }

    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }
}
