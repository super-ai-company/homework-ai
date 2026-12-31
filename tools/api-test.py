#!/usr/bin/env python3
"""接口行为测试：越权、签名、额度、幂等、改判、注销。直接对本机后端和 homework_dev 库，不调用模型。
用法: tools/test.sh（会起好后端和假模型）
"""
import json, subprocess, urllib.error, urllib.request, uuid
from pathlib import Path

BASE = "http://127.0.0.1:19130"
IMG = (Path(__file__).parent / "fixtures/english.jpg").read_bytes()
n = 0


def req(m, path, body=None, token="", raw=None, ctype="application/json"):
    d = raw if raw is not None else json.dumps(body).encode() if body is not None else None
    r = urllib.request.Request(BASE + path, d, {"Content-Type": ctype, "X-MP-Token": token}, method=m)
    try:
        with urllib.request.urlopen(r, timeout=30) as x: b = x.read(); return x.status, (json.loads(b)["data"] if b[:1] == b"{" else b)
    except urllib.error.HTTPError as e:
        b = e.read(); return e.code, (json.loads(b)["code"] if b[:1] == b"{" else b)


def up(tok, hid, no, raw=IMG):
    b = "x" + uuid.uuid4().hex
    body = f'--{b}\r\nContent-Disposition: form-data; name="pageNo"\r\n\r\n{no}\r\n--{b}\r\nContent-Disposition: form-data; name="file"; filename="a.jpg"\r\n\r\n'.encode() + raw + f"\r\n--{b}--\r\n".encode()
    return req("POST", f"/api/mp/homeworks/{hid}/pages", token=tok, raw=body, ctype=f"multipart/form-data; boundary={b}")


def sql(q): return subprocess.run(["mysql", "-uroot", "homework_dev", "-N", "-e", q], capture_output=True, text=True, check=True).stdout.strip()


def eq(what, got, want):
    global n; n += 1
    if got != want: raise SystemExit(f"✗ {what}: 得到 {got!r}，应为 {want!r}")
    print("✓", what)


def user(): return req("POST", "/api/mp/auth/login", {"code": "", "devId": "dev-test-" + uuid.uuid4().hex[:12]})[1]["token"]



def main():
    a, b = user(), user()
    eq("口令不对进不来", req("POST", "/api/mp/auth/login", {"code": "", "devId": "guess-" + uuid.uuid4().hex[:12]})[0], 503)
    eq("没登录不能看", req("GET", "/api/mp/me")[0], 401)
    eq("乱填登录态", req("GET", "/api/mp/me", token="0" * 64)[0], 401)
    eq("库里不存登录态原文", sql(f"select count(*) from hw_session where token_hash='{a}'"), "0")
    eq("年级越界", req("POST", "/api/mp/children", {"name": "x", "grade": 10}, a), (400, "GRADE_INVALID"))
    kid = req("POST", "/api/mp/children", {"name": "甲", "grade": 3}, a)[1]["id"]
    eq("不能给别人的孩子建作业", req("POST", "/api/mp/homeworks", {"childId": kid}, b)[0], 404)
    eq("不能改别人的孩子", req("PUT", f"/api/mp/children/{kid}", {"name": "黑", "grade": 1}, b)[0], 404)
    eq("不能删别人的孩子", req("DELETE", f"/api/mp/children/{kid}", token=b)[0], 404)
    hid = req("POST", "/api/mp/homeworks", {"childId": kid}, a)[1]["id"]
    eq("没照片不能提交", req("POST", f"/api/mp/homeworks/{hid}/submit", {}, a), (400, "NO_PAGE"))
    eq("不是图片", up(a, hid, 1, b"not an image"), (400, "IMAGE_INVALID"))
    eq("超过 6 页", up(a, hid, 7), (400, "PAGE_INVALID"))
    eq("不能往别人的作业传图", up(b, hid, 1)[0], 404)
    eq("上传", up(a, hid, 1)[0], 200)
    eq("同一页重传只留一张", (up(a, hid, 1)[0], sql(f"select count(*) from hw_page where homework_id={hid}")), (200, "1"))
    # 造一条已批好的结果，不走模型
    sql(f"update hw_homework set submitted=1 where id={hid}; update hw_page set status='done',explained=1,subject='数学' where homework_id={hid}")
    pid, uid = sql(f"select id,user_id from hw_page where homework_id={hid}").split()
    sql(f"insert into hw_item(page_id,homework_id,user_id,seq,stem,student,answer,verdict,ai_verdict,x0,y0,x1,y1,cause,hint,steps) values ({pid},{hid},{uid},1,'1+1=','3','2','wrong','wrong',100,100,200,150,'c','h','[\"一\"]'),({pid},{hid},{uid},2,'2+2=','','4','blank','blank',100,200,200,250,'','想','[\"得4\"]'),({pid},{hid},{uid},3,'3+3=','6','6','correct','correct',100,300,200,350,'已讲','','[]')")
    ids = sql(f"select id from hw_item where page_id={pid} order by seq").split()
    sql(f"insert into hw_mistake(user_id,child_id,item_id,subject,knowledge) values ({uid},{kid},{ids[0]},'数学','加法')")
    d = req("GET", f"/api/mp/homeworks/{hid}", token=a)[1]
    it = d["pages"][0]["items"]
    eq("没写的题不给答案（整页）", (it[1]["verdict"], it[1]["answer"]), ("blank", ""))
    one = req("GET", f"/api/mp/items/{ids[1]}", token=a)[1]
    eq("没写的题不给答案（单题）", (one["answer"], one["steps"]), ("", []))
    for w, m, p, body in [("看作业", "GET", f"homeworks/{hid}", None), ("删作业", "DELETE", f"homeworks/{hid}", None), ("看题", "GET", f"items/{ids[0]}", None), ("改判", "PUT", f"items/{ids[0]}/verdict", {"verdict": "correct"}), ("补一处", "POST", f"pages/{pid}/items", {"x": 500, "y": 500, "verdict": "wrong"}), ("出题", "POST", f"items/{ids[0]}/practice", {}), ("重批", "POST", f"pages/{pid}/retry", {}), ("看错题本", "GET", f"mistakes?childId={kid}", None)]:
        eq("不能对别人：" + w, req(m, "/api/mp/" + p, body, b)[0], 404)
    eq("别人的作业列表是空的", req("GET", f"/api/mp/homeworks?childId={kid}", token=b), (200, []))
    img = d["pages"][0]["image"]
    eq("签名图片能打开", req("GET", img)[0], 200)
    eq("改签名打不开", req("GET", img[:-1] + ("0" if img[-1] != "0" else "1"))[0], 403)
    eq("过期地址打不开", req("GET", img.split("?")[0] + "?e=1&s=" + img.split("s=")[1])[0], 403)
    strip = req("GET", f"/api/mp/items/{ids[0]}", token=a)[1]["strip"]
    eq("错题截图能打开", req("GET", strip)[0], 200)
    eq("换截图范围打不开", req("GET", strip.replace("/s/0-", "/s/1-").replace("/s/620-", "/s/1-"))[0], 403)
    eq("路径穿越", req("GET", "/api/files/p/20260101/..%2f..%2fapp.jar?e=9999999999&s=x")[0] in (400, 403, 404), True)
    r = req("PUT", f"/api/mp/items/{ids[0]}/verdict", {"verdict": "correct"}, a)[1]
    eq("改成对：移出错题本", (r["verdict"], r["mistakeId"]), ("correct", None))
    eq("改判进后台", sql(f"select ai_verdict,user_verdict from hw_feedback where item_id={ids[0]}"), "wrong\tcorrect")
    r = req("PUT", f"/api/mp/items/{ids[0]}/verdict", {"verdict": "wrong"}, a)[1]
    eq("改回错：回到错题本，撤销反馈", (r["verdict"], r["mistakeId"] is not None, sql(f"select count(*) from hw_feedback where item_id={ids[0]}")), ("wrong", True, "0"))
    eq("乱填判定", req("PUT", f"/api/mp/items/{ids[0]}/verdict", {"verdict": "unsure"}, a), (400, "VERDICT_INVALID"))
    eq("字写太多", req("PUT", f"/api/mp/items/{ids[0]}/verdict", {"verdict": "wrong", "answer": "九" * 201}, a), (400, "TEXT_TOO_LONG"))
    eq("写的和答案一样还说错", req("PUT", f"/api/mp/items/{ids[0]}/verdict", {"verdict": "wrong", "answer": "3"}, a), (400, "SAME_TEXT"))
    extra = lambda **k: req("POST", f"/api/mp/pages/{pid}/items", {"x": 500, "y": 700, "verdict": "correct", **k}, a)
    eq("补在照片外面", extra(y=1001), (400, "PLACE_INVALID")); eq("补的时候乱填判定", extra(verdict="skip"), (400, "VERDICT_INVALID"))
    own = extra()[1]; eq("补一处对的：立即算数", (own["verdict"], own["own"], req("GET", f"/api/mp/homeworks/{hid}", token=a)[1]["counts"]["correct"]), ("correct", True, 2))
    eq("贴边也不出界", [sql(f"select x0>=0,y0>=0,x1<=1000,y1<=1000,x1-x0,y1-y0 from hw_item where id={r['id']}").split() for r in (extra(x=0, y=0)[1], extra(x=1000, y=1000)[1])], [["1"] * 4 + ["110", "34"]] * 2)
    sql(f"update hw_page set status='explaining' where id={pid}"); eq("还没批完先不能补", extra(), (400, "NOT_READY")); sql(f"update hw_page set status='done' where id={pid}")
    for _ in range(37): extra()
    eq("一页最多补 40 处", extra(), (400, "TOO_MANY"))
    eq("不能划掉别人的错题", req("PUT", f"/api/mp/mistakes/{r['mistakeId']}", {"mastered": True}, b)[0], 404)
    eq("不存在的地址", req("GET", "/nothing")[0], 404)
    eq("编号乱填", req("GET", "/api/mp/items/abc", token=a)[0], 400)
    eq("后台要登录", req("GET", "/api/admin/overview")[0], 401)
    eq("后台反馈要登录", req("GET", "/api/admin/feedback")[0], 401)
    # 额度：每天 3 页
    h2 = req("POST", "/api/mp/homeworks", {"childId": kid}, a)[1]["id"]
    for i in (1, 2, 3, 4): up(a, h2, i)
    eq("超额提交被拦", req("POST", f"/api/mp/homeworks/{h2}/submit", {}, a), (429, "QUOTA"))
    eq("被拦时不进批改队列", sql(f"select count(*) from hw_page where homework_id={h2} and status<>'uploaded'"), "0")
    codes = [up(a, req("POST", "/api/mp/homeworks", {"childId": kid}, a)[1]["id"], 1) for _ in range(3)]
    eq("只传不交也有上限，重传、传坏的都算", (codes[0][0], codes[1][0], codes[2]), (200, 200, (429, "QUOTA")))
    req("DELETE", f"/api/mp/homeworks/{h2}", token=a); eq("删掉草稿也不退次数", up(a, req("POST", "/api/mp/homeworks", {"childId": kid}, a)[1]["id"], 1), (429, "QUOTA"))
    root = Path(__file__).parent.parent / "homework-api/data/images"
    keys = sql(f"select image_key from hw_page where user_id={uid}").split()
    eq("注销前照片在", all((root / k).exists() for k in keys), True)
    eq("注销", req("DELETE", "/api/mp/me", token=a)[0], 200)
    eq("注销后照片全删", any((root / k).exists() for k in keys), False)
    eq("注销后数据全删", sql(f"select (select count(*) from hw_child where user_id={uid})+(select count(*) from hw_item where user_id={uid})+(select count(*) from hw_mistake where user_id={uid})+(select count(*) from hw_session where user_id={uid})"), "0")
    eq("注销后登录态失效", req("GET", "/api/mp/me", token=a)[0], 401)
    dev = "dev-test-" + uuid.uuid4().hex[:12]; login = lambda: req("POST", "/api/mp/auth/login", {"code": "", "devId": dev})[1]["token"]; c = login(); used = lambda: req("GET", "/api/mp/me", token=c)[1]["usedPages"]
    def hand(pages):
        k = req("POST", "/api/mp/children", {"name": "丙", "grade": 3}, c)[1]["id"]; r = req("POST", "/api/mp/homeworks", {"childId": k}, c)
        if r[0] != 200: return r[0]
        for i in range(pages): up(c, r[1]["id"], i + 1)
        return req("POST", f"/api/mp/homeworks/{r[1]['id']}/submit", {}, c)[0]
    eq("交两页", (hand(2), used()), (200, 2)); req("DELETE", "/api/mp/me", token=c); who = sql("select who from hw_usage_left order by pages desc limit 1")
    eq("注销留下的只有摘要", (len(who), dev[4:] in sql("select * from hw_usage_left")), (64, False)); c = login(); eq("注销再来：额度接着算", (used(), hand(2), hand(1), hand(1)), (2, 429, 200, 429))
    req("DELETE", "/api/mp/me", token=c); c = login(); eq("反复注销也一样", (used(), sql(f"select count(*) from hw_usage_left where who='{who}'")), (3, "0")); req("DELETE", "/api/mp/me", token=c)
    print(f"全部通过，{n} 项")


if __name__ == "__main__":
    main()
