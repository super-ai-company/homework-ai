#!/usr/bin/env python3
"""批改流程测试：真后端 + 真 MySQL + 假模型。tools/test.sh 会一起跑。"""
import json, os, runpy, subprocess, sys, threading, time, urllib.request, uuid
from pathlib import Path

sys.argv = ["x"]
T = runpy.run_path(str(Path(__file__).parent / "api-test.py"), run_name="lib")
req, up, sql, eq, user = (T[k] for k in ("req", "up", "sql", "eq", "user"))
ROOT = Path(__file__).parent.parent / "homework-api/data/images"


def plan(**k): urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:19133/plan", json.dumps(k).encode())).read()
def log(): return json.load(urllib.request.urlopen("http://127.0.0.1:19133/log"))
def head(items=(), **k): return {"json": {"photo": "ok", "rotate": 0, "essay": False, "subject": "数学", "title": "测试卷", **k, "items": list(items)}}
def it(stem, student, verdict, y, answer="", x=100, **k): return {"no": "1", "stem": stem, "student": student, "answer": answer, "verdict": verdict, "box": [x, y, x + 100, y + 30], **k}
def ex(*rows): return {"json": {"items": [{"seq": s, "student": st, "verdict": v, "answer": a, "errorType": "计算错误", "knowledge": "加法", "cause": "因为" + v, "hint": "想一想", "steps": ["一", "得" + a]} for s, st, v, a in rows]}}


tok = user(); kid = req("POST", "/api/mp/children", {"name": "测", "grade": 3}, tok)[1]["id"]


def submit():
    hid = req("POST", "/api/mp/homeworks", {"childId": kid}, tok)[1]["id"]; up(tok, hid, 1); req("POST", f"/api/mp/homeworks/{hid}/submit", {}, tok); return hid


def page(hid): return req("GET", f"/api/mp/homeworks/{hid}", token=tok)[1]["pages"][0]


def wait(hid, limit=60):
    t = time.time()
    while time.time() - t < limit:
        p = page(hid)
        if p["status"] in ("done", "failed"): return p
        time.sleep(.3)
    raise SystemExit("等太久 " + p["status"])


def run(**k): plan(**k); return wait(submit())
def brief(p): return [(i["verdict"], i["answer"]) for i in p["items"]]


p = run(top=[head([it("36+47=", "83", "wrong", 100), it("52-28=", "34", "correct", 200), it("读题", "甲", "wrong", 480, "乙")])], bottom=[head([it("读题", "甲", "wrong", 484, "乙"), it("6×9=", "54", "correct", 700)])],
        explain=[ex((2, "34", "wrong", "24"), (3, "甲", "wrong", "乙"), (501, "甲", "wrong", "乙"))])
eq("算式以程序为准；重叠带不重复；确认错的才判错", brief(p), [("correct", "83"), ("wrong", "24"), ("wrong", "乙"), ("correct", "54")])
eq("记下实际应答的模型", sql("select distinct model from hw_ai_call where ok=1"), "fake → fake-real")
eq("错题自动进错题本", len(req("GET", f"/api/mp/mistakes?childId={kid}", token=tok)[1]["list"]), 2)
wid = p["items"][1]["id"]
W = "商店有5箱苹果，每箱12个，卖出18个，还剩多少个？"; p = run(top=[head([it(W, "5×12=60 60-18=32（个）", "correct", 100), it(W, "5×12=60 60-18=41（个）", "correct", 200)])], explain=[ex((1, "5×12=60 60-18=32（个）", "wrong", "42"), (2, "5×12=60 60-18=42（个）", "correct", "42"))])
eq("过程里算不通的等式：不放过，也不冤枉，复核说了算", brief(p), [("wrong", "42"), ("correct", "42")])
p = run(top=[head([it("甲题", "x", "wrong", 100, "y"), it("乙题", "x", "wrong", 200, "y")])], explain=[ex((1, "x", "correct", "x"), (2, "x", "correct", "x")), ex((1, "x", "correct", "x"), (2, "x", "unsure", "x"))])
eq("两次说对就翻案，否则请看一眼", [i["verdict"] for i in p["items"]], ["correct", "unsure"])
many = [it(f"第{i}题", "x", "wrong", 60 + 30 * i, "y") for i in range(12)]; alls = ex(*[(i, "x", "correct", "x") for i in range(1, 13)]); p = run(top=[head(many)], explain=[alls]); eq("争议题超过 10 道也全部裁决", [i["verdict"] for i in p["items"]], ["correct"] * 12)
p = run(top=[head([it("填数", "", "blank", 100, "12345")])], explain=[ex((1, "填了一半", "wrong", "12345"))])
eq("初批没写的，复核后也不露答案", (brief(p), req("GET", f"/api/mp/items/{p['items'][0]['id']}", token=tok)[1]["steps"]), ([("unsure", "")], []))
r = run(top=[head([it("填数", "", "blank", 100, "12345")])], explain=[ex((1, "画对了", "correct", "12345"))]); eq("没写的不会被翻成对", brief(r), [("unsure", "")])
eq("库里也不留答案", sql(f"select answer from hw_item where id={p['items'][0]['id']}"), "")
p = run(top=[head(rotate=90), head([it("1+1=", "2", "correct", 100)])], bottom=[head(rotate=90), head()])
eq("横拍自动转正，宽高对调", (p["status"], p["width"] > p["height"], len(p["items"])), ("done", True, 1))
key = sql(f"select image_key from hw_page where id={p['id']}")
eq("转正后旧图删掉", (len(list((ROOT / key.split('/')[0]).glob('*.jpg'))), int(sql("select count(*) from hw_page"))), (int(sql("select count(*) from hw_page")),) * 2)
p = run(top=[head(rotate=90), head(rotate=180), head([it("1+1=", "2", "correct", 100)])], bottom=[head(rotate=90), head(rotate=180), head()]); eq("第一次转错方向：再转一次就好", (p["status"], len(p["items"]), log()["top"]), ("done", 1, 3))
p = run(top=[head(rotate=90)], bottom=[head(rotate=90)])
eq("模型一直说歪：最多转两次", (p["status"], p["errorCode"]), ("failed", "NOT_HOMEWORK"))
p = run(top=[head([it("甲题", "x", "wrong", 100, "y")])], explain=[{"http": 500}])
eq("复核一直不成：先交对错，没核实的不说错", (p["status"], p["explained"], [i["verdict"] for i in p["items"]]), ("done", False, ["unsure"]))
plan(explain=[ex((1, "x", "wrong", "y"))]); time.sleep(1); r = req("POST", f"/api/mp/items/{p['items'][0]['id']}/explain", {}, tok)[1]
eq("点开时补讲解，核实后才判错并收进错题本", (r["verdict"], r["cause"], r["mistakeId"] is not None), ("wrong", "因为wrong", True))
p = run(top=[{"raw": '{"photo":"ok","items":[{"stem":"1+1=","stu'}, head([it("1+1=", "2", "correct", 100)])])
eq("输出残缺：自动重批，不留半截", (p["status"], len(p["items"])), ("done", 1))
p = run(top=[{"http": 503}, {"http": 503}, {"http": 503}, {"http": 503}, head([it("1+1=", "2", "correct", 100)])]); eq("线路抖动一阵：自己接着批，不用家长点", (p["status"], len(p["items"])), ("done", 1))
p = run(top=[{"drop": True}, head([it("1+1=", "2", "correct", 100)])]); eq("连接被掐断：就地重连，不整页重来", (p["status"], p["errorCode"], log()["top"]), ("done", "", 2))
p = run(top=[head([it("1+1=", "2", "correct", 100)])], bottom=[{"http": 500}])
eq("半页一直失败：整页算没批成，不给半张结果", (p["status"], p["errorCode"], p["items"]), ("failed", "AI_HTTP_500", []))
p = run(top=[{**head([it("1+1=", "2", "correct", 100)]), "model": "cheap-one"}]); eq("网关换了没评测过的模型：宁可不批", (p["status"], p["errorCode"], p["items"]), ("failed", "AI_WRONG_MODEL", []))
plan(top=[head([it("1+1=", "2", "correct", 100)])]); hid = int(sql(f"select homework_id from hw_page where id={p['id']}")); req("POST", f"/api/mp/pages/{p['id']}/retry", {}, tok)
eq("点再批一次能好", wait(hid)["status"], "done")
eq("照片糊", run(top=[head(photo="blurry")], bottom=[head(photo="blurry")])["errorCode"], "BLURRY")
p = run(top=[head([it("1+1=", "2", "correct", 100)])], bottom=[head(photo="blurry")]); eq("半页看不清：请重拍，不悄悄少批半页", (p["status"], p["errorCode"], p["items"]), ("failed", "BLURRY", []))
eq("只有半页有字也能批", run(top=[head(photo="not_homework")], bottom=[head([it("1+1=", "2", "correct", 700)])])["status"], "done")
E = [it("错别字", "座车", "wrong", 100, "坐车", kind="essay"), it("错别字", "很好", "wrong", 200, "真好", kind="essay")]
R = {"praise": ["好"], "improve": ["改"], "before": "甲", "after": "乙"}
p = run(top=[head(E, essay=True, subject="语文")], bottom=[head(essay=True, subject="语文")], essay=[{"json": {"items": [{"seq": 1, "ok": True, "knowledge": "错别字", "cause": "用坐"}, {"seq": 2, "ok": False}], "more": [{"kind": "错别字", "student": "冲跨", "answer": "冲垮", "box": [500, 500, 560, 530]}, {"kind": "错别字", "student": "拿不准", "answer": "拿不住", "box": [500, 600, 560, 630]}], **R}}, {"json": {"items": [{"seq": 900, "ok": True, "knowledge": "错别字", "cause": "塌了"}, {"seq": 901, "ok": False}]}}])
eq("作文：核实过的才圈，新发现的再核实", [i["student"] for i in p["items"]], ["座车", "冲跨"]); eq("作文有点评", p["review"], R)
ms = req("GET", f"/api/mp/mistakes?childId={kid}&subject=%E8%AF%AD%E6%96%87", token=tok)[1]; eq("作文错字进错题本，但不进重练卷", (len(ms["list"]), ms["list"][0]["kind"], ms["printable"], {w["subject"] for w in ms["weak"]}), (2, "essay", 0, {"语文"}))
eq("作文错处不出练习题", req("POST", f"/api/mp/items/{p['items'][0]['id']}/practice", {}, tok), (400, "ESSAY"))
p = run(top=[head(essay=True)], bottom=[head()], essay=[{"json": {"items": [], **R}}]); eq("没有错字的作文也算批完", (p["status"], p["items"], p["review"]["praise"]), ("done", [], ["好"]))
plan(practice=[{"json": {"stem": "17+25=", "answer": "41", "steps": ["乱"]}}]); eq("练习题答案算错时程序改正", req("POST", f"/api/mp/items/{wid}/practice", {}, tok)[1]["answer"], "42")
# 家长改批改：以家长说的为准，讲解照着重写
def fx(**k): return {"json": {"agree": True, "no": "二(1)", "stem": "读题", "student": "甲", "answer": "机器算的", "box": [0, 0, 0, 0], "errorType": "概念不清", "knowledge": "填空", "cause": "家长说得对", "hint": "想一想", "steps": ["一", "二"], **k}}
def fix(i, v, **k): return req("PUT", f"/api/mp/items/{i}/verdict", {"verdict": v, **k}, tok)[1]
def told(i, limit=15):
    t = time.time()
    while (r := req("GET", f"/api/mp/items/{i}", token=tok)[1])["explaining"] and time.time() - t < limit: time.sleep(.2)
    return r
place = lambda i: [int(v) for v in sql(f"select x0,y0,x1,y1 from hw_item where id={i}").split()]
back = lambda i: sql(f"select ai_verdict,user_verdict,content from hw_feedback where item_id={i} order by id desc limit 1")
p = run(top=[head([it("读题", "甲", "correct", 100), it("甲题", "x", "wrong", 200, "y"), it("乙题", "7", "correct", 300)])], explain=[ex((2, "x", "wrong", "y"))]); hf = int(sql(f"select homework_id from hw_page where id={p['id']}")); c1, w2, c3 = [i["id"] for i in p["items"]]
cnt = lambda: {k: v for k, v in req("GET", f"/api/mp/homeworks/{hf}", token=tok)[1]["counts"].items() if v}
plan(fixed=[{**fx(), "delay": 1}]); r = fix(c1, "wrong", answer="乙"); eq("AI 说对、家长说错：立即算错，讲解在后台写", (r["verdict"], r["answer"], r["cause"], r["explaining"], r["mistakeId"] is not None), ("wrong", "乙", "", True, True))
eq("整页里也看得出还在写", [i["writing"] for i in page(hf)["items"]], [True, False, False])
r = told(c1); eq("讲解照家长的答案写，不被机器盖掉", (r["answer"], r["cause"], r["steps"], r["knowledge"]), ("乙", "家长说得对", ["一", "二"], "填空")); eq("后台看得到改了什么", back(c1), "correct\twrong\t正确答案：甲 → 乙")
fix(c1, "correct"); r = fix(c1, "blank"); eq("改成没写：不露答案，也不在错题本", (r["verdict"], r["answer"], r["student"], r["cause"], r["steps"], r["mistakeId"]), ("blank", "", "", "", [], None)); told(c1)
r = fix(w2, "skip"); eq("去掉记号：不计数", (r["verdict"], cnt()), ("skip", {"correct": 1, "blank": 1})); r = fix(w2, "wrong"); eq("反悔放回来：原来的讲解还在，不用重写", (r["cause"], r["explaining"], cnt()), ("因为wrong", False, {"correct": 1, "wrong": 1, "blank": 1}))
fix(w2, "correct"); eq("改过又改回来：就当没改过", (fix(w2, "wrong")["cause"], sql(f"select user_fixed,(select count(*) from hw_feedback where item_id={w2}) from hw_item where id={w2}")), ("因为wrong", "0\t0"))
plan(fixed=[fx(agree=False, cause="我算出来也是这个")]); fix(c3, "wrong"); r = told(c3); eq("模型不同意：结论听家长的，但把话说明白", (r["verdict"], r["errorType"], r["cause"]), ("wrong", "请再核对", "我算出来也是这个")); eq("说错了又没给答案：不拿孩子写的当答案", r["answer"], "机器算的")
plan(fixed=[{**fx(cause="过时的"), "delay": 1.5}]); fix(w2, "wrong", student="z"); fix(w2, "correct"); time.sleep(2.5); r = told(w2); eq("写讲解时又改了：过时的那版不要", (r["verdict"], r["student"], r["cause"]), ("correct", "z", ""))
plan(fixed=[{**fx(cause="第一版"), "delay": 1.5}, fx(cause="第二版")]); fix(w2, "wrong", student="p"); time.sleep(.5); fix(w2, "wrong", student="q"); r = told(w2); eq("写讲解时又改了字：照最新的重写", (r["student"], r["cause"], log()["fixed"]), ("q", "第二版", 2))
plan(fixed=[fx(box=[420, 140, 560, 175], stem="漏掉的题", answer="4")]); r = req("POST", f"/api/mp/pages/{p['id']}/items", {"x": 500, "y": 160, "verdict": "wrong"}, tok)[1]; own = r["id"]; r = told(own)
eq("AI 漏批的补一处：题目、答案、讲解自动补齐，圈贴到字上", (r["own"], r["stem"], r["student"], r["answer"], r["cause"], place(own)), (True, "漏掉的题", "甲", "4", "家长说得对", [420, 140, 560, 175]))
eq("补的按位置排进去", [i["id"] for i in page(hf)["items"]], [c1, own, w2, c3]); eq("补的也进错题本", int(sql(f"select count(*) from hw_mistake where item_id={own}")), 1); eq("后台知道是漏批", back(own)[:10], "none\twrong\t"[:10])
plan(fixed=[fx(stem="7×8=", answer="55", box=[900, 900, 950, 930])]); r = told(req("POST", f"/api/mp/pages/{p['id']}/items", {"x": 200, "y": 500, "verdict": "wrong"}, tok)[1]["id"]); eq("补的是算式：答案以程序算的为准；模型指偏了就不挪圈", (r["answer"], place(r["id"])), ("56", [145, 483, 255, 517]))
eq("自己补的去掉：真的去掉", (fix(own, "skip")["verdict"], req("GET", f"/api/mp/items/{own}", token=tok)[0], int(sql(f"select count(*) from hw_mistake where item_id={own}"))), ("skip", 404, 0))
plan(fixed=[{"http": 500}]); r = req("POST", f"/api/mp/pages/{p['id']}/items", {"x": 700, "y": 700, "verdict": "wrong", "answer": "8"}, tok)[1]; r = told(r["id"], 30); eq("讲解没写成：判定照样算数", (r["verdict"], r["answer"], r["cause"]), ("wrong", "8", "")); plan(fixed=[fx()]); eq("再要一次就有", req("POST", f"/api/mp/items/{r['id']}/explain", {}, tok)[1]["cause"], "家长说得对")
eq("改过的页能导出", req("GET", req("GET", f"/api/mp/pages/{p['id']}/export", token=tok)[1]["url"])[1][:3], b"\xff\xd8\xff")
p = run(top=[head(photo="not_homework")], bottom=[head(photo="not_homework")]); r = req("POST", f"/api/mp/pages/{p['id']}/items", {"x": 300, "y": 300, "verdict": "correct"}, tok)[1]; eq("AI 没批成的页，家长自己批", (p["status"], r["verdict"], sql(f"select status,error_code from hw_page where id={p['id']}")), ("failed", "correct", "done"))
# 空白题：改成错也不能白拿答案
def blank1(): p = run(top=[head([it("填数", "", "blank", 100, "12345")])], explain=[ex((1, "", "blank", "12345"))]); return p["items"][0]["id"]
b = blank1(); plan(fixed=[fx(student="", stem="填数")]); fix(b, "wrong"); r = told(b); eq("空白题改成错、照片上也没字：不给答案", (r["verdict"], r["student"], r["answer"], r["steps"], "先不给答案" in r["cause"], sql(f"select concat(answer,steps) from hw_item where id={b}")), ("wrong", "", "", [], True, "[]"))
plan(fixed=[fx(student="9")]); fix(b, "wrong", student="9"); eq("填上孩子写的：照常讲", (lambda r: (r["answer"], r["cause"]))(told(b)), ("机器算的", "家长说得对"))
b = blank1(); plan(fixed=[fx(student="8")]); fix(b, "wrong"); eq("AI 看漏了、其实写了：照常讲", (lambda r: (r["student"], r["answer"]))(told(b)), ("8", "机器算的"))
plan(fixed=[fx(student="")]); r = told(req("POST", f"/api/mp/pages/{p['id']}/items", {"x": 800, "y": 900, "verdict": "wrong"}, tok)[1]["id"]); eq("补一处空着的说成错：也不给答案", (r["answer"], r["steps"]), ("", []))
r = run(top=[head([it("填数", "", "blank", 100, "12345")])], explain=[ex((1, "画对了", "correct", "12345"))])["items"][0]["id"]; plan(explain=[ex((1, "画对了", "wrong", "12345"))]); r = req("POST", f"/api/mp/items/{r}/explain", {}, tok)[1]; eq("一遍说没写、拿不准的：再要讲解也不露答案", (r["verdict"], r["closed"], r["answer"], r["cause"], r["steps"]), ("unsure", True, "", "", []))
# 复核漏答
two = [it("甲题", "x", "wrong", 100, "y"), it("乙题", "x", "wrong", 200, "y")]
p = run(top=[head(two)], explain=[ex((1, "x", "wrong", "y"))]); eq("复核漏答一道、再问还漏：不算错，不进错题本", ([i["verdict"] for i in p["items"]], log()["explain"], int(sql(f"select count(*) from hw_mistake where item_id={p['items'][1]['id']}"))), (["wrong", "unsure"], 2, 0))
p = run(top=[head(two)], explain=[ex((1, "x", "wrong", "y")), ex((2, "x", "wrong", "y"))]); eq("漏答的再问一次补上了：照常判", [i["verdict"] for i in p["items"]], ["wrong", "wrong"])
p = run(top=[head(two)], explain=[{"json": {"items": []}}]); eq("复核什么都没答：都请看一眼", [i["verdict"] for i in p["items"]], ["unsure", "unsure"])
p = run(top=[head([it("52-28=", "34", "wrong", 100)])], explain=[ex((1, "34", "wrong", "26"))]); eq("复核把算式答案算错了：以程序为准，跟着错的讲解不要", (brief(p), p["items"][0]["cause"]), ([("wrong", "24")], ""))
# 还在核对的，单题接口也不先说错
plan(top=[head(two)], explain=[{**ex((1, "x", "wrong", "y"), (2, "x", "wrong", "y")), "delay": 3}]); hx = submit()
while not (q := page(hx))["items"] or q["status"] != "explaining": time.sleep(.2)
r = req("GET", f"/api/mp/items/{q['items'][0]['id']}", token=tok)[1]; eq("核对中的题单独打开：只说核对中", (r["verdict"], r["answer"], r["steps"], r["explaining"]), ("checking", "", [], True)); wait(hx)
# 等讲解时家长先定了
p = run(top=[head([it("甲题", "x", "wrong", 100, "y")])], explain=[{"http": 500}]); u = p["items"][0]["id"]; plan(explain=[{**ex((1, "x", "wrong", "y")), "delay": 2}]); th = threading.Thread(target=req, args=("POST", f"/api/mp/items/{u}/explain", {}, tok)); th.start(); time.sleep(.7); fix(u, "correct"); th.join()
r = req("GET", f"/api/mp/items/{u}", token=tok)[1]; eq("补讲解时家长改成对：晚到的结果不要", (r["verdict"], r["cause"], r["mistakeId"], int(sql(f"select count(*) from hw_mistake where item_id={u}"))), ("correct", "", None, 0))
# 照片一定删干净
gone = lambda f, s=8: next((True for _ in range(s * 5) if not f.exists() or time.sleep(.2)), False)
plan(top=[head([it("1+1=", "2", "correct", 100)])]); hx = submit(); wait(hx); f = ROOT / sql(f"select image_key from hw_page where homework_id={hx}"); keep = f.read_bytes(); f.unlink(); f.mkdir(); (f / "x").write_text("占着")
eq("文件一时删不掉：先记着", (req("DELETE", f"/api/mp/homeworks/{hx}", token=tok)[0], int(sql("select count(*) from hw_trash")), f.exists()), (200, 1, True)); (f / "x").unlink(); eq("过一会儿自己删掉", (gone(f), time.sleep(.5), int(sql("select count(*) from hw_trash"))), (True, None, 0))
old, new = (f.with_name(uuid.uuid4().hex + ".jpg") for _ in range(2)); old.write_bytes(keep); new.write_bytes(keep); os.utime(old, (time.time() - 90000,) * 2); eq("没人用的旧照片清掉，刚存的不动", (gone(old), new.exists()), (True, True)); new.unlink()
used = {ROOT / k for k in sql("select image_key from hw_page").split()}; [os.utime(k, (time.time() - 90000,) * 2) for k in used]; time.sleep(3); eq("有作业在用的照片一张不少", all(k.exists() for k in used), True)
# 弄懂的进度
plan(top=[head([it("甲", "x", "wrong", 100, "y"), it("乙", "", "blank", 200, "y"), it("丙", "z", "correct", 300)])], explain=[ex((1, "x", "wrong", "y"), (2, "", "blank", "y"))], practice=[{"json": {"stem": "1+2=", "answer": "3", "steps": ["数一数"]}}])
hp = submit(); p = wait(hp); w1, b1 = p["items"][0]["id"], p["items"][1]["id"]
row = lambda: next(h for h in req("GET", f"/api/mp/homeworks?childId={kid}", token=tok)[1] if h["id"] == hp)["counts"]
eq("刚批完：都还没弄懂", (row()["done"], [i["done"] for i in p["items"]]), (0, [False] * 3))
pr = req("POST", f"/api/mp/items/{w1}/practice", {}, tok)[1]["id"]
eq("练习没做对：留在错题本", (req("PUT", f"/api/mp/practices/{pr}", {"right": False}, tok)[1], req("GET", f"/api/mp/items/{w1}", token=tok)[1]["practices"][0]["result"], row()["done"]), ({"done": False}, 0, 0))
eq("练习做对了：原题划掉", (req("PUT", f"/api/mp/practices/{pr}", {"right": True}, tok)[1], req("GET", f"/api/mp/items/{w1}", token=tok)[1]["done"], row()["done"]), ({"done": True}, True, 1))
eq("没写的补好了", (req("PUT", f"/api/mp/items/{b1}/done", {"done": True}, tok)[0], [i["done"] for i in page(hp)["items"]], row()["done"]), (200, [True, True, False], 2))
eq("不是没写的题不能点补好了", req("PUT", f"/api/mp/items/{w1}/done", {"done": True}, tok)[0], 404)
req("PUT", f"/api/mp/items/{w1}/verdict", {"verdict": "correct"}, tok); eq("改判成对：不再算要看的，也不算弄懂的", (row()["wrong"], row()["done"]), (0, 1))
req("PUT", f"/api/mp/items/{w1}/verdict", {"verdict": "wrong"}, tok); eq("改回错：重新算没弄懂", row()["done"], 1)
hm = req("GET", f"/api/mp/home?childId={kid}", token=tok)[1]; k = hm["pick"]; n = k["open"]
eq("首页一次取齐", (hm["childId"], len(hm["homeworks"]) > 5, hm["me"]["children"][0]["id"], len(k["queue"]) == n, k["queue"][0] == k["item"]["id"], abs(k["item"]["stripRatio"] - 0.26) < .02, req("GET", k["item"]["strip"])[0]), (kid, True, kid, True, True, True, 200))
eq("换一道：轮一圈都不重复", len({req("GET", f"/api/mp/mistakes/pick?childId={kid}&skip={i}", token=tok)[1]["item"]["id"] for i in range(n)}), n)
eq("选中的孩子不在了：换成第一个", req("GET", "/api/mp/home?childId=99999999", token=tok)[1]["childId"], kid)
# 导出
other = user(); done = page(hid)
eq("别人的首页是空的", (req("GET", f"/api/mp/home?childId={kid}", token=other)[1]["childId"], req("GET", f"/api/mp/home?childId={kid}", token=other)[1]["homeworks"]), (0, []))
for what, m, path, body in (("挑别人的题", "GET", f"mistakes/pick?childId={kid}", None), ("划别人的练习", "PUT", f"practices/{pr}", {"right": True}), ("补别人的题", "PUT", f"items/{b1}/done", {"done": False})): eq("不能" + what, req(m, "/api/mp/" + path, body, other)[0], 404)
eq("不能导出别人的批改图", req("GET", f"/api/mp/pages/{done['id']}/export", token=other)[0], 404); eq("不能打印别人的错题", req("GET", f"/api/mp/mistakes/export?childId={kid}", token=other)[0], 404)
img = req("GET", req("GET", f"/api/mp/pages/{done['id']}/export", token=tok)[1]["url"]); eq("批改图是 JPG", (img[0], img[1][:3]), (200, b"\xff\xd8\xff"))
u = req("GET", f"/api/mp/mistakes/export?childId={kid}", token=tok)[1]["url"]; pdf = req("GET", u); eq("错题卷是 PDF", (pdf[0], pdf[1][:5], b"%%EOF" in pdf[1][-8:]), (200, b"%PDF-", True))
eq("换成别的孩子打不开", req("GET", u.replace(f"/w/{kid}-", f"/w/{kid + 1}-"))[0], 403)
w = req("GET", f"/api/mp/mistakes?childId={kid}", token=tok)[1]["week"]; eq("本周小结有数", w["pages"] > 5 and w["wrong"] > 0, True)
# 批到一半删作业、服务重启
hid = submit(); wait(hid); sql(f"update hw_page set status='explaining',attempts=7,claimed_at=now()-interval 9 minute where homework_id={hid}"); eq("讲解反复崩的页不卡队列", wait(hid)["status"], "done")
eq("乱填学科不给打印", req("GET", f"/api/mp/mistakes/export?childId={kid}&subject=x", token=tok)[0], 400)
plan(top=[{**head([it("1+1=", "3", "wrong", 100)]), "delay": 2}]); hid = submit(); time.sleep(1); eq("批到一半删作业", req("DELETE", f"/api/mp/homeworks/{hid}", token=tok)[0], 200); time.sleep(3)
eq("删掉的不会再冒出来", sql(f"select (select count(*) from hw_item where homework_id={hid})+(select count(*) from hw_page where homework_id={hid})"), "0")
plan(top=[head([it("1+1=", "2", "correct", 100)])]); hid = submit(); wait(hid)
sql(f"update hw_page set status='grading',attempts=1,claimed_at=now()-interval 9 minute where homework_id={hid}"); eq("重启丢下的任务会接着批", wait(hid)["status"], "done")
sql(f"update hw_page set status='grading',attempts=7,claimed_at=now()-interval 9 minute where homework_id={hid}"); eq("反复出事的页不再重试", wait(hid)["status"], "failed")
plan(top=[head([it("甲", "x", "wrong", 60 + 40 * i, "y") for i in range(10)])], bottom=[head([it("乙", "x", "correct", 560 + 40 * i) for i in range(10)])], explain=[ex(*[(s, "x", "wrong", "y") for s in range(1, 11)])])
hs = [submit() for _ in range(24)]; ps = [wait(h, 120) for h in hs]
eq("24 页同时排队：全部批完、无一出错重来", {(p["status"], p["errorCode"], len(p["items"])) for p in ps}, {("done", "", 20)})
req("DELETE", "/api/mp/me", token=tok); req("DELETE", "/api/mp/me", token=other)
print("流程测试全部通过")
