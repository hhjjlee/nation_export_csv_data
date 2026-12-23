"""assets/app.ico 생성: python3 assets/make_icon.py"""
from pathlib import Path
from PIL import Image, ImageDraw


def draw(size):
    k = 8
    s = size * k
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    u = s / 32
    r = (3 if size > 20 else 2) * u
    # 밝은·어두운 작업 표시줄 모두에서 보이는 파랑 계열. 왼쪽 큰 칸 + 오른쪽 두 칸.
    d.rounded_rectangle((2 * u, 3 * u, 17 * u, 29 * u), r, fill=(37, 99, 235, 255))
    d.rounded_rectangle((19 * u, 3 * u, 30 * u, 15 * u), r, fill=(96, 165, 250, 255))
    d.rounded_rectangle((19 * u, 17 * u, 30 * u, 29 * u), r, fill=(56, 189, 248, 255))
    return im.resize((size, size), Image.LANCZOS)


sizes = [16, 20, 24, 32, 40, 48, 64, 256]
images = [draw(s) for s in sizes]
images[-1].save(Path(__file__).with_name("app.ico"), sizes=[(s, s) for s in sizes], append_images=images[:-1])
