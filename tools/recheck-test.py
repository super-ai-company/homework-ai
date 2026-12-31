#!/usr/bin/env python3
"""分两遍批的测试：第一遍快批，再细看一遍补漏。真后端 + 真 MySQL + 假模型，tools/test.sh 会一起跑。"""
import json, runpy, sys, time, urllib.request
from pathlib import Path

sys.argv = ["x"]
T = runpy.run_path(str(Path(__file__).parent / "api-test.py"), run_name="lib")
req, up, sql, eq, user = (T[k] for k in ("req", "up", "sql", "eq", "user"))


def plan(**k): urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:19133/plan", json.dumps(k).encode())).read()
def log(): return json.load(urllib.request.urlopen("http://127.0.0.1:19133/log"))
def head(items=(), **k): return {"json": {"photo": "ok", "rotate": 0, "essay": False, "subject": "数学", "title": "测试卷", **k, "items": list(items)}}
def it(stem, student, verdict, y, answer="", x=100, w=100, **k): return {"no": "1", "stem": stem, "student": student, "answer": answer, "verdict": verdict, "box": [x, y, x + w, y + 30], **k}
def ex(*rows): return {"json": {"items": [{"seq": s, "student": st, "verdict": v, "answer": a, "errorType": "计算错误", "knowledge": "加法", "cause": "细看" + v, "hint": "想一想", "steps": ["一", "得" + a]} for s, st, v, a in rows]}}


tok = user(); kid = req("POST", "/api/mp/children", {"name": "测", "grade": 3}, tok)[1]["id"]


def submit():
    hid = req("POST", "/api/mp/homeworks", {"childId": kid}, tok)[1]["id"]; up(tok, hid, 1); req("POST", f"/api/mp/homeworks/{hid}/submit", {}, tok); return hid


def page(hid): return req("GET", f"/api/mp/homeworks/{hid}", token=tok)[1]["pages"][0]


def until(hid, ok, limit=60):
    t = time.time()
    while time.time() - t < limit:
        p = page(hid)
        if ok(p): return p
        time.sleep(.2)
    raise SystemExit(f"等太久 {p['status']} {p['look']}")


def run(**k): plan(**k); return until(submit(), lambda p: p["status"] in ("done", "failed") and p["look"] != "doing")
def brief(p): return [(i["stem"], i["verdict"]) for i in p["items"]]
def slow(step, s=2): return {**step, "delay": s}


A, B, C = it("甲", "1", "correct", 100), it("乙", "2", "wrong", 200, "9"), it("丙", "3", "correct", 300)
plan(top=[head([A, B, C])], explain=[ex((2, "2", "wrong", "9"))], top2=[slow(head([A, B, C]))], explain2=[ex()])
h = submit(); p = until(h, lambda p: p["status"] == "done"); eq("第一遍批完就能看，不等细看", (p["look"], brief(p)), ("doing", [("甲", "correct"), ("乙", "wrong"), ("丙", "correct")]))
row = lambda hid: next(r for r in req("GET", f"/api/mp/homeworks?childId={kid}", token=tok)[1] if r["id"] == hid)
eq("列表里看得出还在细看", int(row(h)["looking"]), 1)
p = until(h, lambda p: p["look"] != "doing"); eq("两遍一样：什么都不动", (p["look"], p["found"], len(p["items"]), log().get("explain2", 0)), ("done", 0, 3, 0)); eq("细看单独记一笔", sql(f"select count(*) from hw_ai_call where purpose='recheck' and page_id={p['id']}"), "2")

p = run(top=[head([A])], top2=[head([A, it("漏掉的", "", "blank", 400, "8")])], explain2=[ex((1, "", "blank", "8"))])
eq("漏掉的空：细看补上，按位置排好", (brief(p), p["found"], p["items"][1]["answer"]), ([("甲", "correct"), ("漏掉的", "blank")], 1, "")); eq("补上的空库里也不留答案", sql(f"select concat(answer,'|',steps) from hw_item where id={p['items'][1]['id']}"), "|[]")
p = run(top=[head([A, C])], top2=[head([A, it("中间漏的", "5", "wrong", 200, "6"), C])], explain2=[ex((1, "5", "wrong", "6"))]); eq("漏掉的错题：补上、进错题本", (brief(p), p["items"][1]["cause"], int(sql(f"select count(*) from hw_mistake where item_id={p['items'][1]['id']}"))), ([("甲", "correct"), ("中间漏的", "wrong"), ("丙", "correct")], "细看wrong", 1))
p = run(top=[head([A])], top2=[head([it("甲", "1", "wrong", 100, "7")])], explain2=[ex((1, "1", "wrong", "7"))]); eq("第一遍判对、后两次都说错：改过来", (brief(p), p["items"][0]["answer"], p["found"]), ([("甲", "wrong")], "7", 1))
p = run(top=[head([A])], top2=[head([it("甲", "1", "wrong", 100, "7")])], explain2=[ex((1, "1", "correct", "1"))]); eq("细看说错、核对说对：不冤枉", (brief(p), p["found"]), ([("甲", "correct")], 0))
p = run(top=[head([B])], explain=[ex((1, "2", "wrong", "9"))], top2=[head([it("乙", "2", "correct", 200)])], explain2=[ex((1, "2", "correct", "2"))]); eq("第一遍说错、后两次都说对：请看一眼，移出错题本", (brief(p), int(sql(f"select count(*) from hw_mistake where item_id={p['items'][0]['id']}"))), ([("乙", "unsure")], 0))
p = run(top=[head([B])], explain=[ex((1, "2", "unsure", "9"))], top2=[head([it("乙", "2", "correct", 200)])], explain2=[ex((1, "2", "correct", "2"))]); eq("拿不准的，后两次都说对：算对", brief(p), [("乙", "correct")])
p = run(top=[head([A])], top2=[head([A, it("没看清", "5", "wrong", 400, "6")])], explain2=[ex((1, "5", "correct", "5")), ex((1, "5", "correct", "5"))]); eq("漏的、三次里两次说对：只打个勾", (brief(p), p["found"], log()["explain2"]), ([("甲", "correct"), ("没看清", "correct")], 0, 2))
p = run(top=[head([it("甲", "1", "correct", 100), it("乙", "2", "wrong", 200, "9", w=200), it("丙", "3", "correct", 300)])], explain=[ex((2, "2", "wrong", "9"))], top2=[head([it("甲", "1", "correct", 104, x=190), it("乙", "2", "wrong", 200, "9", w=60), it("丙", "3", "correct", 300)])]); eq("圈偏了、圈大了的挪正，不多画一个", ([sql(f"select x0,x1 from hw_item where id={i['id']}") for i in p["items"]], p["found"]), (["190\t290", "100\t160", "100\t200"], 0))
p = run(top=[head([it("甲", "1", "correct", 100, x=200), it("乙", "2", "correct", 200, x=200), it("丙", "3", "correct", 300, x=300)])], top2=[head([it("甲", "1", "correct", 100, x=120, w=60), it("乙", "2", "correct", 200, x=120, w=60), it("丙", "3", "correct", 300, x=180, w=60), it("漏的", "", "blank", 400, x=240, w=60)])], explain2=[ex((1, "", "blank", ""))]); eq("细看整体报歪了：按比例校正，原来的不动", [sql(f"select x0,x1 from hw_item where id={i['id']}") for i in p["items"]], ["200\t300", "200\t300", "300\t400", "400\t500"])
p = run(top=[head([it("一行两空", "1", "correct", 100, w=140), it("一行两空", "2", "correct", 100, x=260, w=140)])], top2=[head([it("一行两空", "1 2", "correct", 100, w=300)])]); eq("第一遍分两处、细看并成一处：圈不动", [sql(f"select x0,x1 from hw_item where id={i['id']}") for i in p["items"]], ["100\t240", "260\t400"])
p = run(top=[head([it("一行两空", "1 2", "correct", 100, w=300)])], top2=[head([it("一行两空", "1", "correct", 100, w=140), it("一行两空", "2", "wrong", 100, "3", x=260, w=140)])], explain2=[ex((1, "2", "wrong", "3"))]); eq("第一遍并成一处、细看分成两处：错的单独圈出来", sorted((i["verdict"], i["student"]) for i in p["items"]), [("correct", "1 2"), ("wrong", "2")])

plan(top=[head([A, B])], explain=[ex((2, "2", "wrong", "9"))], top2=[slow(head([it("甲", "1", "wrong", 100, "7"), it("乙", "2", "correct", 200), it("新的", "5", "wrong", 500, "6")]), 3)], explain2=[ex((1, "1", "wrong", "7"), (2, "2", "correct", "2"), (3, "5", "wrong", "6"))], fixed=[ex()])
h = submit(); p = until(h, lambda p: p["status"] == "done"); a, b = [i["id"] for i in p["items"]]
req("PUT", f"/api/mp/items/{a}/verdict", {"verdict": "blank"}, tok); mk = req("GET", f"/api/mp/items/{b}", token=tok)[1]["mistakeId"]; req("PUT", f"/api/mp/mistakes/{mk}", {"mastered": True}, tok); own = req("POST", f"/api/mp/pages/{p['id']}/items", {"x": 150, "y": 515, "verdict": "correct"}, tok)[1]["id"]
p = until(h, lambda p: p["look"] != "doing"); eq("细看的时候家长改过、弄懂、补上的：一律不碰", ({i["id"]: i["verdict"] for i in p["items"]}, p["found"]), ({a: "blank", b: "wrong", own: "correct"}, 0))

p = run(top=[head([A])], top2=[{"http": 500}]); eq("细看没做成：第一遍的结果照用", (p["status"], p["look"], brief(p)), ("done", "failed", [("甲", "correct")]))
p = run(top=[head([A])], top2=[{"http": 500}, {"http": 500}, head([A, it("漏掉的", "", "blank", 400)])], explain2=[ex((1, "", "blank", ""))]); eq("线路抖一下：隔一会儿再细看", (p["look"], p["found"]), ("done", 1))
p = run(top=[head([it("填", "", "blank", 100)])], explain=[ex((1, "", "blank", ""))], top2=[head([it("填", "7", "correct", 100, "7")])], explain2=[ex((1, "7", "correct", "7"))]); i = p["items"][0]["id"]; r = req("GET", f"/api/mp/items/{i}", token=tok)[1]
eq("第一遍没写、细看说写对了：请看一眼，但哪里都不给答案", (brief(p), p["items"][0]["answer"], p["items"][0]["cause"], r["answer"], r["cause"], r["steps"], sql(f"select concat(answer,cause,steps) from hw_item where id={i}")), ([("填", "unsure")], "", "", "", "", [], "[]"))
many = [it(f"第{i}题", "x", "correct", 60 + 40 * i) for i in range(11)]; p = run(top=[head(many)], top2=[head([{**m, "verdict": "wrong", "answer": "y"} for m in many])], explain2=[ex(*[(i, "x", "wrong", "y") for i in range(1, 11)]), {"http": 500}]); eq("细看到一半失败：第一遍的结果一处不动", (p["look"], p["found"], {i["verdict"] for i in p["items"]}, int(sql(f"select count(*) from hw_mistake k join hw_item i on i.id=k.item_id where i.page_id={p['id']}"))), ("failed", 0, {"correct"}, 0))
E = lambda w, r, y: it("错别字", w, "wrong", y, r, kind="essay")
p = run(top=[head([E("座车", "坐车", 100)], essay=True)], essay=[{"json": {"items": [{"seq": 1, "ok": True, "knowledge": "错别字", "cause": "用坐"}], "praise": ["好"], "improve": [], "before": "", "after": ""}}], top2=[head([E("座车", "坐车", 104), E("冲跨", "冲垮", 300), E("拿不准", "拿不住", 400)], essay=True)], essay2=[{"json": {"items": [{"seq": 1, "ok": True, "knowledge": "错别字", "cause": "塌了"}, {"seq": 2, "ok": False}]}}])
eq("作文：细看出的错字核实过才圈，点评不变", ([(i["student"], i["cause"]) for i in p["items"]], p["review"]["praise"], p["found"]), ([("座车", "用坐"), ("冲跨", "塌了")], ["好"], 1))
plan(top=[head([A])], top2=[slow(head([A, it("新的", "5", "wrong", 500, "6")]))], explain2=[ex((1, "5", "wrong", "6"))]); h = submit(); until(h, lambda p: p["status"] == "done"); req("DELETE", f"/api/mp/homeworks/{h}", token=tok); time.sleep(4); eq("细看时作业被删：不留东西", sql(f"select (select count(*) from hw_item where homework_id={h})+(select count(*) from hw_page where homework_id={h})"), "0")
p = run(top=[head([A])], top2=[head([A])]); sql(f"update hw_page set recheck=2,recheck_at=now(3)-interval 9 minute where id={p['id']}"); time.sleep(3); eq("重启丢下的细看会接着做", sql(f"select recheck from hw_page where id={p['id']}"), "3"); sql(f"update hw_page set recheck=2,looks=3,recheck_at=now(3)-interval 9 minute where id={p['id']}"); time.sleep(3); eq("反复出事的不再细看", sql(f"select recheck from hw_page where id={p['id']}"), "4")
plan(top=[head([it("甲", str(i), "correct", 60 + 40 * i) for i in range(10)])], bottom=[head()], top2=[slow(head([it("甲", str(i), "correct", 60 + 40 * i) for i in range(10)]), .3)]); hs = [submit() for _ in range(12)]; ps = [until(x, lambda p: p["look"] == "done", 90) for x in hs]; eq("12 页一起来：都细看完，没有多出来的", {(p["status"], p["found"], len(p["items"])) for p in ps}, {("done", 0, 10)})
req("DELETE", "/api/mp/me", token=tok); print("两遍批改测试全部通过")
