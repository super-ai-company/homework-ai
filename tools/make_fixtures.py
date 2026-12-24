"""生成带标准答案的测试作业：印刷题目 + 手写体作答，再做成手机拍歪、有阴影的样子。
用法: python tools/make_fixtures.py   输出 tools/fixtures/<名>.jpg 和 <名>.json（每题的对错和作答框，坐标 0-1）
"""
import glob, json, random
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

OUT = Path(__file__).parent / "fixtures"
FONTS = "/System/Library/AssetsV2/com_apple_MobileAsset_Font8/*/AssetData/"
PRINT = "/System/Library/Fonts/Supplemental/Songti.ttc"
HAND = glob.glob(FONTS + "Hanzipen.ttc")[0]
W, H = 1240, 1754

# (印刷题目, 手写作答, verdict, 作答 x, y)
SHEETS = {
    "math": ("三年级数学 课堂练习", "一、直接写出得数", [
        ("1.  36 + 47 =", "83", "correct", 380, 330), ("2.  52 - 28 =", "34", "wrong", 960, 330),
        ("3.  7 × 8 =", "56", "correct", 380, 440), ("4.  63 ÷ 9 =", "7", "correct", 960, 440),
        ("5.  6 × 9 =", "56", "wrong", 380, 550), ("6.  400 - 156 =", "244", "correct", 960, 550),
        ("7.  25 × 4 =", "100", "correct", 380, 660), ("8.  84 ÷ 4 =", "", "blank", 960, 660),
        ("9.  小明有 24 颗糖，平均分给 4 个小朋友，每人分到几颗？", "24 × 4 = 96（颗）", "wrong", 190, 880),
        ("10. 一个长方形长 8 厘米，宽 5 厘米，它的周长是多少厘米？", "(8 + 5) × 2 = 26（厘米）", "correct", 190, 1120),
        ("11. 商店有 5 箱苹果，每箱 12 个，卖出 18 个，还剩多少个？", "5 × 12 = 60   60 - 18 = 32（个）", "wrong", 190, 1360)]),
    "english": ("Unit 5  Exercises", "Fill in the blanks with the correct form.", [
        ("1. She ______ (go) to school by bus every day.", "goes", "correct", 230, 330),
        ("2. They ______ (play) football yesterday.", "play", "wrong", 240, 470),
        ("3. There ______ (be) two books on the desk.", "is", "wrong", 250, 610),
        ("4. My brother can ______ (swim) very well.", "swim", "correct", 400, 750),
        ("5. I have three ______ (child).", "childs", "wrong", 340, 890),
        ("6. He is ______ (tall) than me.", "taller", "correct", 230, 1030)]),
}


def make(name, title, sub, rows):
    rnd = random.Random(name)
    im = Image.new("RGB", (W, H), "#fbfaf5")
    d = ImageDraw.Draw(im)
    f = ImageFont.truetype(PRINT, 36, index=6)
    d.text((W / 2, 130), title, font=ImageFont.truetype(PRINT, 50, index=1), fill="#222", anchor="mm")
    d.text((110, 220), sub, font=f, fill="#222")
    truth, prev = [], None
    for i, (q, a, verdict, x, y) in enumerate(rows, 1):
        long = name == "math" and i >= 9
        qx = 110 if name != "math" or long or x < 600 else 690
        qy = y - 75 if long else y
        d.text((qx, qy), q, font=f, fill="#222")
        box = None
        if a:
            hf = ImageFont.truetype(HAND, 52 if long else 50)
            ay = y - 12 if name == "math" else y - 22
            layer = Image.new("RGBA", im.size)
            ImageDraw.Draw(layer).text((x, ay), a, font=hf, fill=(38, 52, 120, 235))
            layer = layer.rotate(rnd.uniform(-1.2, 1.2), center=(x, ay), resample=Image.BICUBIC)
            im.paste(layer, (0, 0), layer)
            box = layer.getbbox()
        truth.append({"no": str(i), "answer": a, "verdict": verdict, "box": box})
    # 透视 + 桌面 + 阴影
    CW, CH = 1500, 2000
    src = [(0, 0), (W, 0), (W, H), (0, H)]
    dst = [(140, 120), (1370, 90), (1420, 1890), (90, 1860)]
    fwd, inv = coeffs(src, dst), coeffs(dst, src)
    warped = im.transform((CW, CH), Image.PERSPECTIVE, inv, Image.BICUBIC)
    mask = Image.new("L", im.size, 255).transform((CW, CH), Image.PERSPECTIVE, inv)
    desk = Image.new("RGB", (CW, CH), "#8a6a4c")
    desk.paste(warped, (0, 0), mask)
    shade = Image.linear_gradient("L").rotate(35, expand=True).resize((CW, CH)).point(lambda v: 150 + v * 105 // 255)
    desk = Image.composite(desk, Image.new("RGB", (CW, CH), "#2a2016"), shade).filter(ImageFilter.GaussianBlur(0.7))
    desk.save(OUT / f"{name}.jpg", quality=82)
    for t in truth:
        if t["box"]:
            x0, y0, x1, y1 = t["box"]
            pts = [apply(fwd, p) for p in ((x0, y0), (x1, y0), (x1, y1), (x0, y1))]
            t["box"] = [round(v, 4) for v in (min(p[0] for p in pts) / CW, min(p[1] for p in pts) / CH,
                                              max(p[0] for p in pts) / CW, max(p[1] for p in pts) / CH)]
    (OUT / f"{name}.json").write_text(json.dumps(truth, ensure_ascii=False, indent=1))


def coeffs(a, b):
    """把 a 四点映到 b 四点的八个透视系数（高斯消元）"""
    m = []
    for (x, y), (u, v) in zip(a, b):
        m.append([x, y, 1, 0, 0, 0, -u * x, -u * y, u]); m.append([0, 0, 0, x, y, 1, -v * x, -v * y, v])
    for i in range(8):
        p = max(range(i, 8), key=lambda r: abs(m[r][i])); m[i], m[p] = m[p], m[i]
        m[i] = [v / m[i][i] for v in m[i]]
        for r in range(8):
            if r != i:
                m[r] = [v - m[r][i] * w for v, w in zip(m[r], m[i])]
    return [r[8] for r in m]


def apply(c, p):
    x, y = p; k = c[6] * x + c[7] * y + 1
    return (c[0] * x + c[1] * y + c[2]) / k, (c[3] * x + c[4] * y + c[5]) / k


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    for n, (t, s, r) in SHEETS.items():
        make(n, t, s, r)
