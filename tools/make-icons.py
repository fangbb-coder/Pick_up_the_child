# -*- coding: utf-8 -*-
"""重新生成启动图标（纯位图 PNG）。

为什么重做图标：
卓易通是 HarmonyOS NEXT 上的安卓兼容容器，安装 APK 时要自己从包里提取
桌面图标，它只认位图 PNG。之前 mipmap-anydpi-v26/ic_launcher.xml 是个
<bitmap> 包装器，aapt2 打包后 application-icon-* 全部指向 .xml，
容器渲染失败 —— 表现就是「装完没有桌面图标」。

现在只保留各密度的 PNG，删掉 anydpi-v26 的 XML 包装器。

图形：蓝底圆角方块 + 白色人像 + 三道信号波（BLE 信标接近）。
4 倍超采样绘制后缩放，小尺寸下边缘依然干净。

用法：python tools/make-icons.py
"""
import os
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")

BLUE_TOP = (36, 130, 255)
BLUE_BOTTOM = (11, 95, 255)

DENSITIES = [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]

SS = 4  # 超采样倍数
W = 1024  # 设计画布
WHITE = (255, 255, 255, 255)


def background(size, round_shape):
    """蓝底渐变 + 圆角方块（或圆形）遮罩。"""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for y in range(size):
        t = y / max(1, size - 1)
        c = tuple(int(BLUE_TOP[i] + (BLUE_BOTTOM[i] - BLUE_TOP[i]) * t) for i in range(3))
        d.line([(0, y), (size, y)], fill=c + (255,))

    mask = Image.new("L", (size, size), 0)
    md = ImageDraw.Draw(mask)
    if round_shape:
        md.ellipse([0, 0, size - 1, size - 1], fill=255)
    else:
        md.rounded_rectangle([0, 0, size - 1, size - 1], radius=int(size * 0.22), fill=255)
    img.putalpha(mask)
    return img


def glyph():
    """人像 + 信号波（返回 RGBA 白色图形）。"""
    s = W * SS
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    k = s / W

    def box(x0, y0, x1, y1):
        return [x0 * k, y0 * k, x1 * k, y1 * k]

    # 人像：头 + 肩身
    d.ellipse(box(255, 235, 465, 445), fill=WHITE)
    d.rounded_rectangle(box(225, 500, 495, 800), radius=int(135 * k), fill=WHITE)

    # 信号波：三道同心弧
    cx, cy = 620 * k, 340 * k
    for r in (130, 230, 330):
        d.arc(
            [cx - r * k, cy - r * k, cx + r * k, cy + r * k],
            start=-52,
            end=52,
            fill=WHITE,
            width=int(52 * k),
        )

    return img.resize((W, W), Image.LANCZOS)


def render(size, round_shape):
    bg = background(size, round_shape)
    g = glyph().resize((size, size), Image.LANCZOS)
    bg.alpha_composite(g)
    return bg


def main():
    for folder, size in DENSITIES:
        out = os.path.join(RES, "mipmap-" + folder)
        os.makedirs(out, exist_ok=True)
        render(size, False).save(os.path.join(out, "ic_launcher.png"))
        render(size, True).save(os.path.join(out, "ic_launcher_round.png"))
        print("mipmap-%s  %dx%d" % (folder, size, size))
    print("done")


if __name__ == "__main__":
    main()
