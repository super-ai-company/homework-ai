#!/opt/homebrew/bin/python3
"""开发机专用：127.0.0.1:19131 → 模型接口，并从钥匙串补上密钥（应用本身不接触密钥）。默认走内网 AI 网关。
原因：macOS 不允许本机 Java 直接访问局域网；部署到服务器后不需要它。
换一条线路：HOMEWORK_RELAY_UP=<接口地址，不带 /v1> HOMEWORK_RELAY_KEY=<钥匙串条目>/<账号>
"""
import http.server, os, subprocess, urllib.error, urllib.request

UP = os.environ.get("HOMEWORK_RELAY_UP") or "http://192.168.1.84:18081"
ITEM, WHO = (os.environ.get("HOMEWORK_RELAY_KEY") or "xmanx-ai-gateway-vision/xm-vision").split("/")
KEY = subprocess.run(["security", "find-generic-password", "-s", ITEM, "-a", WHO, "-w"],
                     capture_output=True, text=True, check=True).stdout.strip()


class H(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        req = urllib.request.Request(UP + self.path, body, {"Content-Type": "application/json", "Authorization": "Bearer " + KEY,
                                                            "User-Agent": self.headers.get("User-Agent", "homework-api/1.0")})
        try:
            with urllib.request.urlopen(req, timeout=200) as r:
                self.send_response(r.status); self.send_header("Content-Type", r.headers.get("Content-Type", "application/json")); self.send_header("Connection", "close"); self.end_headers()
                while chunk := r.read1(4096): self.wfile.write(chunk); self.wfile.flush()
                self.close_connection = True
                return
        except urllib.error.HTTPError as e:
            code, out = e.code, e.read()
        except Exception as e:  # noqa: BLE001
            code, out = 502, str(e).encode()
        self.send_response(code); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(out)))
        self.end_headers(); self.wfile.write(out)

    def log_message(self, *a): pass


http.server.ThreadingHTTPServer(("127.0.0.1", 19131), H).serve_forever()
