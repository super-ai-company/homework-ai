#!/usr/bin/env python3
"""批改评测：把 tools/fixtures 的卷子走一遍真实接口，和标准答案逐题比。换模型前后都要跑。
过关标准：冤枉 0 处，漏判或标偏不超过 5%。
用法: python3 tools/eval.py [接口地址] [--only math,real1]
  本机默认 http://127.0.0.1:19130，不用口令；测远端时试用口令从标准输入读，不放命令行：
  ssh <服务器> 'cat <密钥目录>/homework.wechat.trial-key' | python3 tools/eval.py https://homework.xmanx.com
"""
import argparse, json, sys, time, urllib.request, uuid
from pathlib import Path

ap = argparse.ArgumentParser()
ap.add_argument("base", nargs="?", default="http://127.0.0.1:19130")
ap.add_argument("--all", action="store_true", help="判对的也列出来")
ap.add_argument("--only", default="", help="只测哪几张，逗号分隔")
ap.add_argument("--out", default="", help="把批改图和逐题结果存到这个目录")
A = ap.parse_args()
BASE = A.base.rstrip("/")
LOCAL = BASE.startswith(("http://127.0.0.1", "http://localhost"))
if not LOCAL and sys.stdin.isatty(): sys.exit("测远端要从标准输入给试用口令，用法见文件开头")
KEY = "dev" if LOCAL else sys.stdin.readline().strip()
if not KEY: sys.exit("标准输入里没有口令")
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


def save(token, name, p):
    d = Path(A.out); d.mkdir(parents=True, exist_ok=True)
    (d / f"{name}.json").write_text(json.dumps(p, ensure_ascii=False, indent=1))
    if p["status"] != "done": return
    url = call("GET", f"/pages/{p['id']}/export", token=token)["url"]
    with urllib.request.urlopen(url if url.startswith("http") else BASE + url, timeout=60) as r: (d / f"{name}.jpg").write_bytes(r.read())


def iou(a, b):
    w, h = min(a[2], b[2]) - max(a[0], b[0]), min(a[3], b[3]) - max(a[1], b[1])
    if w <= 0 or h <= 0: return 0
    i = w * h
    return i / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - i)


def main():
    token = call("POST", "/auth/login", {"code": "", "devId": KEY + "-eval-" + uuid.uuid4().hex[:12]})["token"]
    unfair = missed = total = 0  # 冤枉（对的说成错）一处都不行；漏判和标偏了另算
    kid = call("POST", "/children", {"name": "评测", "grade": 1}, token)["id"]
    for f in sorted(FX.glob("*.jpg")):
        if A.only and f.stem not in A.only.split(","): continue
        truth = json.loads(f.with_suffix(".json").read_text())
        meta = truth if isinstance(truth, dict) else {"grade": 3, "items": truth}
        call("PUT", f"/children/{kid}", {"name": "评测", "grade": meta["grade"]}, token)
        hid = call("POST", "/homeworks", {"childId": kid}, token)["id"]
        upload(token, hid, 1, f)
        call("POST", f"/homeworks/{hid}/submit", {}, token)
        t = time.time(); shown = first = ready = None
        while True:
            p = call("GET", f"/homeworks/{hid}", token=token)["pages"][0]
            if p["items"] and first is None: first = time.time() - t
            if p["status"] in ("explaining", "done") and shown is None: shown = time.time() - t
            if p["status"] in ("done", "failed") and ready is None: ready = time.time() - t; early = {(i["id"], i["verdict"]) for i in p["items"]}
            if p["status"] == "failed" or p["status"] == "done" and p.get("look") != "doing": break
            time.sleep(1)
        items = p["items"]; used = time.time() - t
        if A.out: save(token, f.stem, p)
        print(f"== {f.stem}: {p['status']} {p['errorCode']} 第一笔 {first or 0:.0f}s 出对错 {shown or 0:.0f}s 讲解完 {ready:.0f}s 细看完 {used:.0f}s 共 {len(items)} 处 讲解={p['explained']} 细看={p.get('look')} 补改={p.get('found')}")
        late = [i for i in items if (i["id"], i["verdict"]) not in early]
        for i in late: print("    细看后", i["verdict"], i["no"], i["stem"][:22], "| 写", i["student"][:20])
        if "expect" in meta:  # 真卷：不逐空对答案，只看有没有冤枉和漏报
            for e in meta["expect"]:
                n = sum(i["verdict"] in e["verdict"] and i["y0"] >= e["y"][0] and i["y1"] <= e["y"][1] for i in items)
                ok = e["min"] <= n <= e["max"]; total += e["min"]; missed += max(0, e["min"] - n)
                if "wrong" in e["verdict"]: unfair += max(0, n - e["max"])
                print("   ", "✓" if ok else "✗", e["what"], n)
        else:
            for e in meta["items"]:
                box = [v * 1000 for v in e["box"]] if e["box"] else None
                hit = max(items, key=lambda i: iou(box, [i["x0"], i["y0"], i["x1"], i["y1"]]), default=None) if box else next((i for i in items if i["verdict"] == "blank"), None)
                o = iou(box, [hit["x0"], hit["y0"], hit["x1"], hit["y1"]]) if box and hit else 1
                ok = bool(hit) and hit["verdict"] == e["verdict"] and o > 0.3; total += 1
                if hit and hit["verdict"] == "wrong" and e["verdict"] != "wrong": unfair += 1
                elif not ok and "known" not in e: missed += 1
                if not ok: print("    ✗" if "known" not in e else "    △ 已知短板", e["no"], "应", e["verdict"], "得", hit and hit["verdict"], f"重合 {o:.2f}")
            print("    标准答案", len(meta["items"]), "题")
        if p.get("review"): print("    点评", json.dumps(p["review"], ensure_ascii=False))
        for i in items:
            if i["verdict"] != "correct" or A.all: print("   ", i["verdict"], i["no"], i["stem"][:22], "| 写", i["student"][:20], "| 应", i["answer"], "|", i["knowledge"], "|", i["cause"] or i["hint"])
    call("DELETE", "/me", token=token)  # 注销测试账号，照片和记录一起删，不影响后台统计
    ok = unfair == 0 and missed <= max(2, total * 0.05)
    print("过关" if ok else "没过关", f"：冤枉 {unfair} 处，漏判或标偏 {missed} 处，共 {total} 处"); sys.exit(not ok)


main()
