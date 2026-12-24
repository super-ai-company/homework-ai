// 生成小程序图片素材：node tools/preview/make-assets.mjs <LXGWWenKai-Regular.ttf 路径>（字体 OFL 开源，可商用，不进仓库）
import { chromium } from 'playwright-core';
import fs from 'node:fs'; import path from 'node:path'; import { fileURLToPath } from 'node:url';
const OUT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../homework-miniapp/images');
const font = fs.readFileSync(process.argv[2]).toString('base64');
const TICK = 'M7 31C12 34 18 41 22 49C29 32 41 15 56 5C44 19 32 36 24 56C23 58 20 58 19 56C16 48 11 39 7 31Z';
const browser = await chromium.launch(); const page = await browser.newPage({ deviceScaleFactor: 1 });
async function shot(name, w, h, body, { transparent = true, jpg = false } = {}) {
  await page.setViewportSize({ width: w, height: h });
  await page.setContent(`<style>@font-face{font-family:W;src:url(data:font/ttf;base64,${font})}*{margin:0;box-sizing:border-box}body{width:${w}px;height:${h}px;overflow:hidden;font-family:"PingFang SC"}</style>${body}`);
  await page.evaluate(() => document.fonts.ready);
  const f = path.join(OUT, name); fs.mkdirSync(path.dirname(f), { recursive: true });
  await page.screenshot({ path: f, omitBackground: transparent, ...(jpg ? { type: 'jpeg', quality: 82 } : {}) });
  console.log(name, fs.statSync(f).size);
}
// 首页示范作业：印刷题 + 铅笔字。红笔由小程序实时画上去，位置见 pages/home/home.js 的 DEMO
const rows = [['36 + 47 =', '83'], ['52 - 28 =', '34'], ['7 × 8 =', '56'], ['63 ÷ 9 =', '7'], ['400 - 156 =', '244'], ['25 × 4 =', '100'], ['84 ÷ 4 =', '21'], ['15 × 6 =', '90']];
let sheet = '<div style="position:absolute;inset:0;background:#fff"></div><svg width="1340" height="680" style="position:absolute">';
for (let y = 40; y < 660; y += 145) sheet += `<path d="M0 ${y + 122}H1340" stroke="#CFE3D8" stroke-width="3"/>`;
sheet += '</svg>';
rows.forEach(([q, a], i) => {
  const x = i % 2 ? 640 : 70, y = 88 + Math.floor(i / 2) * 145;
  sheet += `<div style="position:absolute;left:${x}px;top:${y}px;font:400 58px/1 'Songti SC';color:#26303B;letter-spacing:1px;white-space:nowrap">${q.replace('-', '−')}<span style="font:400 74px/58px W;color:#59626D;margin-left:18px;display:inline-block;transform:rotate(${[-2, 1.5, 2, -3, -1, 2, 1, -2][i]}deg)">${a}</span></div>`;
});
await shot('demo-sheet.jpg', 1340, 660, sheet, { transparent: false, jpg: true });
await shot('demo-note.png', 330, 150, `<div style="font:400 58px/66px W;color:#D9281E;transform:rotate(-4deg);padding:14px 8px;white-space:nowrap">十位退了1<br>是 24</div>`);
const red = '#D9281E', ink = '#8793A1';
const icon = {
  home: c => `<rect x="14" y="10" width="46" height="60" rx="5" fill="none" stroke="${c}" stroke-width="5"/><path d="M24 27H42M24 41H36" stroke="${c}" stroke-width="5" stroke-linecap="round"/><g transform="translate(32 26) scale(.72)"><path d="${TICK}" fill="${c}" stroke="#fff" stroke-width="9" paint-order="stroke"/></g>`,
  book: c => `<path d="M16 14C16 11 18 9 21 9H64V60H22C18 60 16 62 16 65C16 69 18 71 22 71H64" fill="none" stroke="${c}" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"/><path d="M30 24L50 44M50 24L30 44" stroke="${c}" stroke-width="5.5" stroke-linecap="round"/>`,
  me: c => `<circle cx="40" cy="27" r="15" fill="none" stroke="${c}" stroke-width="5"/><path d="M12 70C14 53 26 48 40 48C54 48 66 53 68 70" fill="none" stroke="${c}" stroke-width="5" stroke-linecap="round"/>`,
};
for (const [k, f] of Object.entries(icon)) for (const [s, c] of [['', ink], ['-active', red]]) await shot(`tabbar/${k}${s}.png`, 81, 81, `<svg width="81" height="81" viewBox="0 0 80 80">${f(c)}</svg>`);
const logo = s => `<svg width="${s}" height="${s}" viewBox="0 0 144 144"><rect width="144" height="144" fill="#fff"/><g stroke="#A9CDBB" fill="none"><rect x="15" y="15" width="114" height="114" stroke-width="4"/><path d="M72 15V129M15 72H129" stroke-width="2.5" stroke-dasharray="6 5"/></g><g transform="translate(17 12) scale(1.9)"><path d="${TICK}" fill="${red}" stroke="${red}" stroke-width="2.4" stroke-linejoin="round"/></g></svg>`;
await shot('logo.png', 288, 288, logo(288), { transparent: false });
await shot('share.jpg', 1000, 800, `<div style="position:absolute;inset:0;background:#EAF2ED"></div><div style="position:absolute;left:70px;top:210px;width:860px;height:440px;background:#fff;transform:rotate(-2deg);overflow:hidden;box-shadow:0 20px 50px #1e2b3a22"><div style="position:relative;transform:scale(.64);transform-origin:0 0;width:1340px;height:680px">${sheet}<svg width="150" height="150" viewBox="0 0 60 60" style="position:absolute;left:440px;top:20px"><path d="${TICK}" fill="${red}"/></svg><svg width="150" height="150" viewBox="0 0 60 60" style="position:absolute;left:400px;top:170px"><path d="${TICK}" fill="${red}"/></svg><svg width="230" height="150" viewBox="0 0 200 100" preserveAspectRatio="none" style="position:absolute;left:885px;top:40px"><path d="M120 8C60 2 10 20 8 50C6 84 70 96 120 92C170 88 196 68 192 44C188 16 130 4 84 14" fill="none" stroke="${red}" stroke-width="5"/></svg></div></div><div style="position:absolute;left:70px;top:60px;font:600 76px/1.2 'PingFang SC';color:#1E2B3A">拍一张，红笔帮你批</div>`, { transparent: false, jpg: true });
await browser.close();
