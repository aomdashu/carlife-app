# -*- coding: utf-8 -*-
"""生成高清抗锯齿 CarLife 3.3 启动图标（Endfield 深色 + #B8FF3D 信号绿）。

以 1024x1024 超采样绘制，再用 LANCZOS 缩放到各密度目录，消除旧图标锯齿与模糊。
"""
import math
import os
from PIL import Image, ImageDraw, ImageFilter

OUT_ROOT = os.path.join(os.path.dirname(__file__), 'res', 'icon')
SIZE = 1024


def rounded_rect_mask(size, radius):
    mask = Image.new('L', (size, size), 0)
    d = ImageDraw.Draw(mask)
    d.rounded_rectangle([0, 0, size - 1, size - 1], radius=radius, fill=255)
    return mask


def make_background(size):
    """深色径向渐变底座 + 极细金属描边。"""
    img = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    px = img.load()
    cx, cy = size * 0.5, size * 0.42
    max_d = size * 0.78
    for y in range(size):
        dy = y - cy
        for x in range(size):
            dx = x - cx
            t = min(1.0, math.sqrt(dx * dx + dy * dy) / max_d)
            # #202A31 -> #101519
            r = int(32 * (1 - t) + 16 * t)
            g = int(42 * (1 - t) + 21 * t)
            b = int(49 * (1 - t) + 25 * t)
            px[x, y] = (r, g, b, 255)

    mask = rounded_rect_mask(size, int(size * 0.225))
    out = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)

    # 内侧微亮细边（提升车机深色桌面辨识度）
    rim = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    rd = ImageDraw.Draw(rim)
    inset = int(size * 0.014)
    rd.rounded_rectangle(
        [inset, inset, size - 1 - inset, size - 1 - inset],
        radius=int(size * 0.212),
        outline=(255, 255, 255, 36),
        width=max(2, int(size * 0.012)),
    )
    out = Image.alpha_composite(out, rim)
    return out


def draw_thick_arc(draw, cx, cy, radius, thickness, start_deg, end_deg, color):
    """用多段圆形采样绘制完全平滑、圆头收口的粗弧线（比 PIL arc 更光滑）。"""
    r_half = thickness / 2.0
    steps = 720
    for i in range(steps + 1):
        ang = math.radians(start_deg + (end_deg - start_deg) * (i / float(steps)))
        x = cx + math.cos(ang) * radius
        y = cy + math.sin(ang) * radius
        draw.ellipse([x - r_half, y - r_half, x + r_half, y + r_half], fill=color)


def build_icon():
    base = make_background(SIZE)

    # 极淡仪表同心刻度环（背景质感）
    ring = Image.new('RGBA', (SIZE, SIZE), (0, 0, 0, 0))
    d_ring = ImageDraw.Draw(ring)
    cx, cy = SIZE * 0.48, SIZE * 0.50
    for rr, alpha, w in [(SIZE * 0.385, 18, 4), (SIZE * 0.435, 10, 3)]:
        d_ring.ellipse([cx - rr, cy - rr, cx + rr, cy + rr],
                       outline=(184, 255, 61, alpha), width=w)
    base = Image.alpha_composite(base, ring)

    # 信号绿光晕
    dot_x = SIZE * 0.725
    dot_y = SIZE * 0.50
    dot_r = SIZE * 0.088
    glow = Image.new('RGBA', (SIZE, SIZE), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gr = dot_r * 1.9
    gd.ellipse([dot_x - gr, dot_y - gr, dot_x + gr, dot_y + gr], fill=(184, 255, 61, 95))
    glow = glow.filter(ImageFilter.GaussianBlur(radius=SIZE * 0.045))
    base = Image.alpha_composite(base, glow)

    # 主图形：白色粗 C 弧（圆头收口）+ 信号绿圆点
    fg = Image.new('RGBA', (SIZE, SIZE), (0, 0, 0, 0))
    fd = ImageDraw.Draw(fg)
    c_radius = SIZE * 0.238
    c_thick = SIZE * 0.118
    # 开口朝右：44° -> 316°
    draw_thick_arc(fd, cx, cy, c_radius, c_thick, 44.0, 316.0, (245, 247, 248, 255))
    fd.ellipse([dot_x - dot_r, dot_y - dot_r, dot_x + dot_r, dot_y + dot_r],
               fill=(184, 255, 61, 255))
    base = Image.alpha_composite(base, fg)

    # 独立透明层叠加柔和内高光，避免直接覆盖 alpha 通道产生发灰斑块
    spec = Image.new('RGBA', (SIZE, SIZE), (0, 0, 0, 0))
    sd = ImageDraw.Draw(spec)
    hr = dot_r * 0.32
    sd.ellipse([dot_x - dot_r * 0.25 - hr, dot_y - dot_r * 0.25 - hr,
                dot_x - dot_r * 0.25 + hr, dot_y - dot_r * 0.25 + hr],
               fill=(255, 255, 255, 110))
    spec = spec.filter(ImageFilter.GaussianBlur(radius=dot_r * 0.14))
    base = Image.alpha_composite(base, spec)

    targets = [
        ('drawable-mdpi', 48),
        ('drawable-hdpi', 144),
        ('drawable-xhdpi', 192),
        ('drawable-xxhdpi', 288),
    ]
    for folder, px_size in targets:
        out_dir = os.path.join(OUT_ROOT, folder)
        os.makedirs(out_dir, exist_ok=True)
        resized = base.resize((px_size, px_size), Image.LANCZOS)
        # PNG8 (FASTOCTREE 256色带透明通道) 体积大幅减小且肉眼无损
        pal = resized.quantize(colors=256, method=Image.FASTOCTREE, dither=Image.NONE)
        out_path = os.path.join(out_dir, 'ic_launcher.png')
        pal.save(out_path, 'PNG', optimize=True)
        print('  wrote %s (%dx%d, %d B)' % (out_path, px_size, px_size, os.path.getsize(out_path)))


if __name__ == '__main__':
    build_icon()
