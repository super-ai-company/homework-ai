#!/usr/bin/env python3
"""评测本身的测试：错圈一道、漏掉一道，条数对得上也不能过。不调用模型。"""
import json, runpy
from pathlib import Path

E = runpy.run_path(str(Path(__file__).parent / "eval.py"), run_name="lib"); accused, missing = E["accused"], E["missing"]
load = lambda n: json.loads((Path(__file__).parent / f"fixtures/{n}.json").read_text())


def eq(what, got, want):
    if got != want: raise SystemExit(f"✗ {what}: 得到 {got!r}，应为 {want!r}")


def item(t, verdict=None, dy=0):
    x0, y0, x1, y1 = (round(v * 1000) for v in t["box"]); return {"verdict": verdict or t["verdict"], "student": t["answer"], "x0": x0, "y0": y0 + dy, "x1": x1, "y1": y1 + dy}


for name in ("science", "reading", "math", "junior", "english", "chinese"):
    M = load(name); T = [t for t in M["items"] if t["box"]]; blank = [{"verdict": "blank", "student": "", "x0": 0, "y0": 0, "x1": 9, "y1": 9}] * any(not t["box"] for t in M["items"]); right = [item(t) for t in T] + blank
    eq(name + " 全批对", (len(accused(M, right)), missing(M, right)[0]), (0, 0))
    a, b = next(i for i, t in enumerate(T) if t["verdict"] == "correct"), next(i for i, t in enumerate(T) if t["verdict"] == "wrong")
    swap = [item(t, {a: "wrong", b: "correct"}.get(i)) for i, t in enumerate(T)] + blank
    eq(name + " 错圈一道又漏一道", (len(accused(M, swap)), missing(M, swap)[0] > 0), (1, True))
    eq(name + " 多圈一处没有的", len(accused(M, right + [{"verdict": "wrong", "student": "没有这处", "x0": 5, "y0": 5, "x1": 40, "y1": 30}])), 1)
M = load("science"); t = M["items"][1]; far = [item(x) for x in M["items"] if x is not t] + [item(t, dy=45)]; eq("真错圈偏了：算标偏，不算冤枉", (len(accused(M, far)), missing(M, far)[0]), (0, 1))
M = load("essay"); w = lambda s: {"verdict": "wrong", "student": s, "x0": 1, "y0": 1, "x1": 9, "y1": 9}
eq("作文圈到对的字", len(accused(M, [w("座火车"), w("沙滩")])), 1); eq("同一种错圈四次不算找齐", missing(M, [w("推了")] * 4)[0], 3)
eq("真卷没有错题，圈了就是冤枉", len(accused(load("real1"), [w("x")])), 1)
print("评测规则测试通过")
