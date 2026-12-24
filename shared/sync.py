#!/usr/bin/env python3
"""把 shared/standard.json 写进各端：python3 shared/sync.py；加 --check 只核对不写。"""
import json, re, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
S = json.loads((ROOT / "shared/standard.json").read_text("utf-8"))
C, V = S["colors"], S["app_version"]
TOKENS = " ".join(f"--{k}: #{v};" for k, v in C.items())
OUT = {
    "homework-miniapp/app.wxss": (r"/\* 标准开始[\s\S]*?标准结束 \*/", f"/* 标准开始：由 shared/sync.py 生成，不要手改 */\npage {{ {TOKENS} }}\n/* 标准结束 */"),
    "homework-admin/src/style.css": (r"/\* 标准开始[\s\S]*?标准结束 \*/", f"/* 标准开始：由 shared/sync.py 生成，不要手改 */\n:root {{ {TOKENS} }}\n/* 标准结束 */"),
    "homework-miniapp/utils/config.js": (r"version: '[\d.]+'", f"version: '{V}'"),
    "homework-admin/package.json": (r'"version": "[\d.]+"', f'"version": "{V}"'),
    "homework-api/pom.xml": (r"(?<=<artifactId>homework-api</artifactId>\n  )<version>[\d.]+</version>", f"<version>{V}</version>"),
}


def run(check):
    bad = []
    for f, (pat, new) in OUT.items():
        p = ROOT / f; s = p.read_text("utf-8")
        if not re.search(pat, s): bad.append(f"{f} 里找不到标准的位置"); continue
        t = re.sub(pat, lambda _: new, s, count=1)
        if t != s:
            if check: bad.append(f"{f} 和标准不一致，跑一次 shared/sync.py")
            else: p.write_text(t, "utf-8"); print("已更新", f)
    return bad


if __name__ == "__main__":
    b = run("--check" in sys.argv); print("\n".join(b) or "一致"); sys.exit(bool(b))
