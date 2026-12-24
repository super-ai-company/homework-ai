// 三页一起批：真卷 + 英语 + 不是作业的图；小屏；后台。node tools/preview/flow2.mjs <输出目录>
import { chromium } from 'playwright-core'; import fs from 'node:fs'; import assert from 'node:assert/strict';
const OUT = process.argv[2]; fs.mkdirSync(OUT, { recursive: true });
const b = await chromium.launch(), ctx = await b.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true }), p = await ctx.newPage(), errs = []; p.on('pageerror', (e) => errs.push(e.message));
const shot = (n, f, q = p) => q.screenshot({ path: `${OUT}/${n}.png`, fullPage: !!f }), tap = (t) => p.getByText(t, { exact: true }).filter({ visible: true }).first().click(), see = (t, ms = 15000) => p.getByText(t).filter({ visible: true }).first().waitFor({ timeout: ms });
await p.goto('http://127.0.0.1:19140/'); await p.evaluate(() => { window.__PICK = ['/fixtures/real1.jpg', '/fixtures/english.jpg', '/mini/images/logo.png']; }); await p.waitForTimeout(2600); await shot('r01-home');
await tap('从相册选，一次最多 6 页'); await see('怎么称呼'); await p.locator('input').fill('小宝'); await tap('一年级'); await p.getByText('我是孩子的监护人').click({ position: { x: 5, y: 5 } }); await tap('好了，去拍作业'); await see('再加一页'); await tap('开始批改 3 页');
await see(/已看 \d+ 处/, 90000); await p.waitForTimeout(6000); await shot('r02-landing');
const t0 = Date.now(); while (Date.now() - t0 < 200000) { const s = await p.evaluate(() => window.__page.data.pages.map((x) => x.status)); if (s.every((x) => ['done', 'failed'].includes(x))) { console.log('页面状态', s, Math.round((Date.now() - t0) / 1000) + 's'); break; } await p.waitForTimeout(1000); }
await p.waitForTimeout(2500); await shot('r03-real', true); await p.getByText('第 2 页').click(); await p.waitForTimeout(1500); await shot('r04-english', true); await p.getByText('第 3 页').click(); await p.waitForTimeout(600); await shot('r05-fail', true);
const small = await ctx.newPage(); await small.setViewportSize({ width: 320, height: 640 }); await small.goto('http://127.0.0.1:19140/'); await small.waitForTimeout(2600); await shot('s01-home', true, small); assert.ok(await small.evaluate(() => document.documentElement.scrollWidth <= 321));
await small.evaluate(() => { const l = window.__page.data.list[0]; wx.navigateTo({ url: '/pages/result/result?id=' + l.id }); }); await small.waitForTimeout(1500); await shot('s02-result', false, small); assert.ok(await small.evaluate(() => document.documentElement.scrollWidth <= 321));
await small.evaluate(() => wx.switchTab({ url: '/pages/mistakes/mistakes' })); await small.waitForTimeout(1500); await shot('s03-mistakes', true, small);
console.log('报错', errs); await b.close(); process.exit(errs.length ? 1 : 0);
