#!/usr/bin/env python3
"""发版前核对各端用没用标准（xm-standard check 会调用）。"""
import re, sys
from pathlib import Path
from urllib.parse import unquote

sys.path.insert(0, str(Path(__file__).parent))
from sync import ROOT, S, run  # noqa: E402

bad = run(True)
colors = {v.upper() for v in S["colors"].values()} | {"FFFFFF"}
MINI = ROOT / "homework-miniapp"
wxss = [p for p in MINI.rglob("*.wxss")]
for p in wxss:
    s = unquote(p.read_text("utf-8")); name = p.relative_to(ROOT)
    for h in set(re.findall(r"#([0-9A-Fa-f]{8}|[0-9A-Fa-f]{6}|[0-9A-Fa-f]{3,4})\b", s)):
        full = (h[:6] if len(h) >= 6 else "".join(c * 2 for c in h[:3])).upper()
        if full not in colors: bad.append(f"{name} 用了标准外的颜色 #{h}")
    small = [float(x) for x in re.findall(r"font-size:\s*([\d.]+)rpx", s) if float(x) < S["type"]["min"]]
    if small: bad.append(f"{name} 有小于 {S['type']['min']}rpx 的字：{small}")
marks = unquote((MINI / "components/marks/marks.wxss").read_text("utf-8")); pen = (ROOT / "homework-api/src/main/java/com/homework/api/service/Pen.java").read_text("utf-8")
for k in ("tick", "tick2", "ring", "ring2"):
    for where, text in (("小程序 marks.wxss", marks), ("服务端 Pen.java", pen)):
        if S["pen"][k] not in text: bad.append(f"{where} 的笔形 {k} 和标准不一样")
for k in ("red", "blue", "ink", "ink-2", "grid"):
    if "0x" + S["colors"][k] not in pen: bad.append(f"服务端 Pen.java 没用标准颜色 {k}")
text = "".join(p.read_text("utf-8") for e in ("*.wxml", "*.js") for p in MINI.rglob(e)); T = S["terms"]
bad += [f"小程序里没有统一用词「{v}」" for v in T.values() if v not in text]
if S["claims"]["slogan"] not in text or S["claims"]["ai_label"] not in text: bad.append("小程序缺标语或「AI 生成」标注")
if S["claims"]["ai_label"] not in (ROOT / "homework-api/src/main/java/com/homework/api/service/Exports.java").read_text("utf-8"): bad.append("导出的批改图缺「AI 生成」标注")
print("\n".join(bad) or "各端和标准一致"); sys.exit(bool(bad))
