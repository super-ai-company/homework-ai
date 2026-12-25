// 后台走查：自己造一条改判和一条建议 → 登录 → 看数据 → 处理 → 退出，最后注销造的账号。会真实调用一次模型。
// 本机：printf 'dev\ndev-only-admin\n' | node tools/preview/admin.mjs <输出目录>；公网：标准输入两行（试用口令、后台密码），再加网址参数
import { chromium } from 'playwright-core'; import fs from 'node:fs'; import assert from 'node:assert/strict';
const OUT = process.argv[2], SITE = process.argv[3] || 'http://127.0.0.1:19130', [KEY, PW] = fs.readFileSync(0, 'utf8').split('\n'); fs.mkdirSync(OUT, { recursive: true });
let token = ''; const api = async (m, u, body) => { const r = await fetch(SITE + '/api/mp' + u, { method: m, headers: { 'X-MP-Token': token, ...(body instanceof FormData ? {} : { 'content-type': 'application/json' }) }, body: body instanceof FormData ? body : body && JSON.stringify(body) }); const j = await r.json(); assert.equal(j.code, 'OK', u + ' ' + j.message); return j.data; };
token = (await api('POST', '/auth/login', { code: '', devId: KEY + '-eval-admin' + Date.now() })).token;
const kid = (await api('POST', '/children', { name: '走查', grade: 3 })).id, hid = (await api('POST', '/homeworks', { childId: kid })).id, f = new FormData();
f.append('pageNo', '1'); f.append('file', new Blob([fs.readFileSync(new URL('../fixtures/math.jpg', import.meta.url))]), 'a.jpg'); await api('POST', `/homeworks/${hid}/pages`, f); await api('POST', `/homeworks/${hid}/submit`, {});
let page; for (let i = 0; i < 120; i++) { page = (await api('GET', '/homeworks/' + hid)).pages[0]; if (['done', 'failed'].includes(page.status)) break; await new Promise((r) => setTimeout(r, 1000)); }
await api('PUT', `/items/${page.items.find((x) => x.verdict === 'wrong').id}/verdict`, { verdict: 'correct' });
await api('PUT', `/items/${page.items.findLast((x) => x.verdict === 'wrong').id}/verdict`, { verdict: 'wrong', student: '家长改的字' }); await api('POST', `/pages/${page.id}/items`, { x: 700, y: 500, verdict: 'blank' }); await api('PUT', `/items/${page.items.find((x) => x.verdict === 'correct').id}/verdict`, { verdict: 'skip' }); const say = '走查建议 ' + Date.now(); await api('POST', '/feedback', { content: say });
const b = await chromium.launch(), p = await b.newPage({ viewport: { width: 1280, height: 860 } }), errs = []; p.on('pageerror', (e) => errs.push(e.message));
try {
  await p.goto(SITE + '/admin/'); await p.getByLabel('管理员密码').fill('wrong-password'); await p.getByTestId('login').click(); await p.getByText('账号或密码不正确').waitFor();
  await p.getByLabel('管理员密码').fill(PW); await p.getByTestId('login').click(); await p.getByText('家长改判率').waitFor(); await p.waitForTimeout(3500); await p.screenshot({ path: OUT + '/adm1.png', fullPage: true });
  await p.getByText('改判和反馈').click(); await p.getByText('家长改成').first().waitFor(); await p.getByText(say).waitFor(); for (const t of ['AI 漏批，家长补成「没写」', '家长说不是作答，去掉了', '判定没变，家长改了字', '→ 家长改的字']) await p.getByText(t).first().waitFor(); await p.waitForTimeout(800); await p.screenshot({ path: OUT + '/adm2.png', fullPage: true });
  await p.locator('article', { hasText: say }).getByRole('button').click(); await p.getByPlaceholder('例如').fill('走查处理'); await p.locator('.el-message-box').getByText('标为已处理').last().click(); await p.getByText(say).waitFor({ state: 'detached' });
  await p.getByText('已处理', { exact: true }).first().click(); await p.getByText('处理说明：走查处理').first().waitFor();
  await p.setViewportSize({ width: 390, height: 844 }); await p.waitForTimeout(300); assert.ok(await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth)); await p.screenshot({ path: OUT + '/adm3.png' });
  await p.getByText('退出').click(); await p.getByTestId('login').waitFor(); assert.deepEqual(errs, []); console.log('后台走查通过');
} finally { await api('DELETE', '/me'); await b.close(); }
