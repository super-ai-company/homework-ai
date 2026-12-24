#!/usr/bin/env python3
"""批改评测：把 tools/fixtures 的卷子走一遍真实接口，和标准答案逐题比。换模型前后都要跑。
用法: python3 tools/eval.py [接口地址，默认 http://127.0.0.1:19130] [试用口令] [只测哪几张，逗号分隔]
"""
import json, sys, time, urllib.request, uuid
from pathlib import Path

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:19130"
KEY = sys.argv[2] if len(sys.argv) > 2 else "dev"  # 试用口令
FX = Path(__file__).parent / "fixtures"


def call(method, path, body=None, token="", raw=None, ctype="application/json"):
    data = raw if raw is not None else json.dumps(body).encode() if body is not None else None
    r = urllib.request.Request(BASE + "/api/mp" + path, data, {"Content-Type": ctype, "X-MP-Token": token}, method=method)
    try:
        with urllib.request.urlopen(r, timeout=180) as x: return json.load(x)["data"]
    except urllib.error.HTTPError as e:
        raise SystemExit(f"{method} {path} -> {e.code} {e.read().decode()[:300]}")


def upload(token, hid, no, file):
    b = uuid.uuid4().hex
    raw = (f'--{b}\r\nContent-Disposition: form-data; name="pageNo"\r\n\r\n{no}\r\n--{b}\r\nContent-Disposition: form-data; name="file"; filename="a.jpg"\r\n'
           f'Content-Type: image/jpeg\r\n\r\n').encode() + file.read_bytes() + f"\r\n--{b}--\r\n".encode()
    call("POST", f"/homeworks/{hid}/pages", token=token, raw=raw, ctype=f"multipart/form-data; boundary={b}")


def iou(a, b):
    w, h = min(a[2], b[2]) - max(a[0], b[0]), min(a[3], b[3]) - max(a[1], b[1])
    if w <= 0 or h <= 0: return 0
    i = w * h
    return i / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - i)


def main():
    token = call("POST", "/auth/login", {"code": "", "devId": KEY + "-eval-" + uuid.uuid4().hex[:12]})["token"]
    bad = 0
    for f in sorted(FX.glob("*.jpg")):
        if len(sys.argv) > 3 and f.stem not in sys.argv[3].split(","): continue
        truth = json.loads(f.with_suffix(".json").read_text())
        meta = truth if isinstance(truth, dict) else {"grade": 3, "items": truth}
        kid = call("POST", "/children", {"name": f.stem[:10], "grade": meta["grade"]}, token)["id"]
        hid = call("POST", "/homeworks", {"childId": kid}, token)["id"]
        upload(token, hid, 1, f)
        call("POST", f"/homeworks/{hid}/submit", {}, token)
        t = time.time(); shown = first = None
        while True:
            p = call("GET", f"/homeworks/{hid}", token=token)["pages"][0]
            if p["items"] and first is None: first = time.time() - t
            if p["status"] in ("explaining", "done") and shown is None: shown = time.time() - t
            if p["status"] in ("done", "failed"): break
            time.sleep(1)
        items = p["items"]
        print(f"== {f.stem}: {p['status']} {p['errorCode']} 第一笔 {first or 0:.0f}s 出对错 {shown or 0:.0f}s 讲解完 {time.time() - t:.0f}s 共 {len(items)} 处 讲解={p['explained']}")
        if "expect" in meta:  # 真卷：不逐空对答案，只看有没有冤枉和漏报
            for e in meta["expect"]:
                n = sum(i["verdict"] in e["verdict"] and i["y0"] >= e["y"][0] and i["y1"] <= e["y"][1] for i in items)
                ok = e["min"] <= n <= e["max"]; bad += not ok
                print("   ", "✓" if ok else "✗", e["what"], n)
        else:
            for e in meta["items"]:
                box = [v * 1000 for v in e["box"]] if e["box"] else None
                hit = max(items, key=lambda i: iou(box, [i["x0"], i["y0"], i["x1"], i["y1"]]), default=None) if box else next((i for i in items if i["verdict"] == "blank"), None)
                o = iou(box, [hit["x0"], hit["y0"], hit["x1"], hit["y1"]]) if box and hit else 1
                ok = bool(hit) and hit["verdict"] == e["verdict"] and o > 0.3; bad += not ok and "known" not in e
                if not ok: print("    ✗" if "known" not in e else "    △ 已知短板", e["no"], "应", e["verdict"], "得", hit and hit["verdict"], f"重合 {o:.2f}")
            print("    标准答案", len(meta["items"]), "题")
        for i in items:
            if i["verdict"] != "correct": print("   ", i["verdict"], i["no"], i["stem"][:22], "| 写", i["student"][:20], "| 应", i["answer"], "|", i["knowledge"], "|", i["cause"] or i["hint"])
    print("不符", bad, "处"); sys.exit(bool(bad))


main()
