// 浏览器预览小程序：node tools/preview/server.mjs [后端地址] → http://127.0.0.1:19140
import http from 'node:http'; import fs from 'node:fs'; import path from 'node:path';
import { HERE, MINI, walk, page } from './shell.mjs';
const FX = path.resolve(HERE, '../fixtures');
const API = process.argv[2] || 'http://127.0.0.1:19130', PORT = 19140;
const MIME = { '.jpg': 'image/jpeg', '.png': 'image/png', '.js': 'text/javascript' };
http.createServer((q, s) => {
  const u = decodeURIComponent(q.url.split('?')[0]);
  if (u.startsWith('/api/')) { const t = new URL(API); const r = http.request({ host: t.hostname, port: t.port, path: q.url, method: q.method, headers: { ...q.headers, host: t.host } }, (x) => { s.writeHead(x.statusCode, x.headers); x.pipe(s); }); r.on('error', () => { s.writeHead(502); s.end(); }); q.pipe(r); return; }
  const send = (f) => { if (!fs.existsSync(f)) { s.writeHead(404); s.end(); return; } s.writeHead(200, { 'content-type': MIME[path.extname(f)] || 'text/plain', 'cache-control': 'no-store' }); fs.createReadStream(f).pipe(s); };
  if (u.startsWith('/mini/')) return send(path.join(MINI, path.normalize(u.slice(5)))); if (u.startsWith('/fixtures/')) return send(path.join(FX, path.basename(u))); if (u === '/runtime.js') return send(path.join(HERE, 'runtime.js'));
  s.writeHead(200, { 'content-type': 'text/html; charset=utf-8' });
  s.end(page(walk(MINI)));
}).listen(PORT, '127.0.0.1', () => console.log('http://127.0.0.1:' + PORT));
