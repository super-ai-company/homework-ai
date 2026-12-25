#!/usr/bin/env python3
"""假模型：按剧本回答，用来测批改流程，不花钱、结果固定。python3 tools/fake-model.py（端口 19133）
POST /plan 设剧本：{"top": 步骤列表, "bottom": …, "explain": …, "essay": …, "practice": …, "fixed": …}，每次请求取下一步，最后一步一直用。
一步 = {"json": 对象} | {"raw": "残缺文本"} | {"http": 500}，可加 "delay": 秒、"model": 冒充别的模型名、"drop": true（不回应直接断开）。GET /log 看各类请求次数。
"""
import http.server, json, threading, time

PLAN, LOG, LOCK = {}, {}, threading.Lock()


def kind(t):
    for k, w in (("fixed", "家长已经亲眼看过"), ("top", "上半部分的（按"), ("bottom", "下半部分的（按"), ("explain", "待核对的作答点"), ("essay", "待核实的"), ("practice", "再练一次")):
        if w in t: return k
    return "?"


class H(http.server.BaseHTTPRequestHandler):
    def send(self, code, body, ctype="application/json"):
        self.send_response(code); self.send_header("Content-Type", ctype); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)

    def do_GET(self): self.send(200, json.dumps(LOG).encode())

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.path == "/plan":
            with LOCK: PLAN.clear(); PLAN.update(b); LOG.clear()
            return self.send(200, b"{}")
        text = next(c["text"] for c in b["messages"][0]["content"] if c["type"] == "text"); k = kind(text) + ("2" if b.get("enable_thinking") else "")  # 细看的那一遍：top2、bottom2、explain2、essay2
        with LOCK:
            n = LOG[k] = LOG.get(k, 0) + 1
            steps = PLAN.get(k) or [{"json": {"photo": "ok", "subject": "数学", "title": "卷", "items": []}}]
            step = steps[min(n, len(steps)) - 1]
        time.sleep(step.get("delay", 0))
        if step.get("drop"): return self.connection.close()  # 模拟连接被掐断
        if "http" in step: return self.send(step["http"], b'{"error":{"message":"fake"}}')
        out = step["raw"] if "raw" in step else json.dumps(step["json"], ensure_ascii=False)
        if not b.get("stream"):
            return self.send(200, json.dumps({"model": step.get("model", "fake-real"), "choices": [{"message": {"content": out}}], "usage": {"prompt_tokens": 1, "completion_tokens": 1}}).encode())
        ev = "".join("data: " + json.dumps({"model": step.get("model", "fake-real"), "choices": [{"delta": {"content": out[i:i + 40]}}]}) + "\n\n" for i in range(0, len(out), 40)) + "data: [DONE]\n\n"
        self.send(200, ev.encode(), "text/event-stream")

    def log_message(self, *a): pass


class S(http.server.ThreadingHTTPServer): request_queue_size = 64


S(("127.0.0.1", 19133), H).serve_forever()
