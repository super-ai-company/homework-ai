// 生成示例作业：node tools/preview/make-demo.mjs <LXGWWenKai-Regular.ttf 路径>
// 产物：images/demo-page.jpg（合成的作业照片，不是真实孩子的）和 utils/demo-data.js（和接口同样格式，位置从排版里量出来）
import { chromium } from 'playwright-core'; import fs from 'node:fs'; import path from 'node:path'; import { fileURLToPath } from 'node:url';
const MINI = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../homework-miniapp'), font = fs.readFileSync(process.argv[2]).toString('base64'), W = 900, H = 1200;
const Q = [
  { no: '1', stem: '36 + 47 =', student: '83', verdict: 'correct' },
  { no: '2', stem: '52 − 28 =', student: '34', answer: '24', verdict: 'wrong', knowledge: '退位减法', errorType: '计算错误', cause: '个位 2 减 8 不够，向十位借了 1，十位的 5 就只剩 4 了。你还是用 5 去减，所以多了 10。', hint: '借走 1 个十以后，十位还剩几？',
    steps: ['个位：2 减 8 不够，向十位借 1 当 10，12 − 8 = 4。', '十位：5 借走 1 剩 4，4 − 2 = 2。', '合起来，52 − 28 = 24。'], practice: { stem: '63 − 27 =', answer: '36', steps: ['个位：13 − 7 = 6。', '十位：6 借走 1 剩 5，5 − 2 = 3。'] } },
  { no: '3', stem: '7 × 8 =', student: '56', verdict: 'correct' },
  { no: '4', stem: '63 ÷ 9 =', student: '像 7，也像 1', answer: '7', verdict: 'unsure', cause: '这个数字像 7，也像 1。如果写的是 7，就对了。', practice: { stem: '72 ÷ 8 =', answer: '9', steps: ['想口诀“八九七十二”，所以 72 ÷ 8 = 9。'] }, draw: '<svg width="46" height="62" viewBox="0 0 46 62" style="vertical-align:-10px"><path d="M10 17C16 15 22 13 28 9C26 24 22 40 18 56" fill="none" stroke="#56606B" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"/></svg>' },
  { no: '5', stem: '400 − 156 =', student: '244', verdict: 'correct' },
  { no: '6', stem: '84 ÷ 4 =', student: '', verdict: 'blank', hint: '把 84 分成 80 和 4，分别除以 4，再把结果合起来。', draw: '<span style="display:inline-block;width:104px;height:54px;vertical-align:-12px"></span>' },
  { no: '7', stem: '小明有 24 颗糖，平均分给 4 个小朋友，每人分到几颗？', student: '24 × 4 = 96（颗）', answer: '24 ÷ 4 = 6（颗）', verdict: 'wrong', knowledge: '平均分', errorType: '概念不清', cause: '你用 24 × 4，算的是 4 个 24。把 24 颗平均分成 4 份，每人分到的应该比 24 少，要用除法。', hint: '每人分到的，应该比 24 多，还是比 24 少？',
    steps: ['“平均分给 4 个小朋友”，就是把 24 分成 4 份。', '求每份是多少，用除法：24 ÷ 4。', '想口诀“四六二十四”，24 ÷ 4 = 6（颗）。'], practice: { stem: '有 32 本书，平均放进 8 个书包，每个书包放几本？', answer: '32 ÷ 8 = 4（本）', steps: ['把 32 平均分成 8 份，用除法。', '想口诀“四八三十二”，所以是 4 本。'] } },
  { no: '8', stem: '一个长方形长 8 厘米，宽 5 厘米，它的周长是多少厘米？', student: '(8 + 5) × 2 = 26（厘米）', verdict: 'correct' }
];
const tilt = [-2, 1.5, 2, 0, -1, 0, -.6, .5], hand = (q, i, size) => `<span data-i="${i}" style="font:400 ${size}px/1 W;color:#56606B;display:inline-block;transform:rotate(${tilt[i]}deg)">${q.draw || q.student}</span>`;
const sums = Q.slice(0, 6).map((q, i) => `<div style="width:50%;height:96px;white-space:nowrap"><b>${q.no}.</b> ${q.stem} &nbsp;${hand(q, i, 58)}</div>`).join('');
const words = Q.slice(6).map((q, k) => `<div style="margin-top:18px"><b>${q.no}.</b> ${q.stem}</div><div style="height:112px;padding:20px 0 0 56px">${hand(q, k + 6, 50)}</div>`).join('');
const html = `<style>@font-face{font-family:W;src:url(data:font/ttf;base64,${font})}*{margin:0;box-sizing:border-box}b{font-weight:400}
body{width:${W}px;height:${H}px;overflow:hidden;background:linear-gradient(112deg,#dcc7a5,#c9ad84 70%,#b99a70)}
.grain{position:absolute;inset:0;background:repeating-linear-gradient(91deg,#7a572e14 0 2px,transparent 2px 9px,#7a572e0d 9px 12px,transparent 12px 31px)}
.paper{position:absolute;left:44px;top:40px;width:812px;height:1130px;padding:66px 58px 0;background:linear-gradient(160deg,#fffefb,#f6f3ea);box-shadow:0 2px 3px #5b43241f,0 26px 46px #5b432452;transform:perspective(2600px) rotateX(1.6deg) rotateZ(-.8deg);font:400 33px/1.5 'Songti SC';color:#262c33}
.light{position:absolute;inset:0;background:radial-gradient(120% 90% at 18% 8%,#fff6 0,transparent 46%),linear-gradient(200deg,transparent 58%,#4a37201f)}</style>
<div class="grain"></div><div class="paper"><div style="text-align:center;font-size:44px;font-weight:700">三年级数学 每日一练</div><div style="text-align:center;font-size:25px;margin:8px 0 26px;color:#4a5058">班级 ________　姓名 ________　日期 ________</div>
<div style="font-weight:700;margin-bottom:18px">一、直接写出得数</div><div style="display:flex;flex-wrap:wrap;padding-left:14px">${sums}</div><div style="font-weight:700;margin-top:12px">二、解决问题</div>${words}</div><div class="light"></div>`;
const b = await chromium.launch(), p = await b.newPage({ viewport: { width: W, height: H } }); await p.setContent(html); await p.evaluate(() => document.fonts.ready);
const boxes = await p.evaluate(([W, H]) => [...document.querySelectorAll('[data-i]')].map((e) => { const r = e.getBoundingClientRect(), k = (v, a) => Math.round(v / a * 1000); return [k(r.left, W), k(r.top, H), k(r.right, W), k(r.bottom, H)]; }), [W, H]);
await p.screenshot({ path: MINI + '/images/demo-page.jpg', type: 'jpeg', quality: 80 }); await b.close();
const items = Q.map(({ draw, ...q }, i) => {
  const [x0, y0, x1, y1] = boxes[i], wide = q.stem.length > 24 || x1 - x0 > 300, right = Math.min(1000, Math.max(620, x1 + 90)); // 截图范围和服务端 Images.Strip.of 一样
  const c = wide ? [0, Math.max(0, y0 - 48), 1000, Math.min(1000, y1 + 40)] : [right - 620, Math.max(0, y0 - 48), right, Math.min(1000, y1 + 40)], w = c[2] - c[0], h = c[3] - c[1];
  return { id: 'demo-' + q.no, ...q, answer: q.answer || (q.verdict === 'correct' ? q.student : ''), steps: q.steps || [], x0, y0, x1, y1, crop: c, stripRatio: +(h * H / (w * W)).toFixed(4), stripBox: [[x0 - c[0], w], [y0 - c[1], h], [x1 - c[0], w], [y1 - c[1], h]].map(([v, a]) => Math.round(v * 1000 / a)) };
});
fs.writeFileSync(MINI + '/utils/demo-data.js', '// 由 tools/preview/make-demo.mjs 生成，不要手改\nmodule.exports = ' + JSON.stringify({ title: '三年级数学 每日一练', image: '/images/demo-page.jpg', width: W, height: H, items }, null, 1) + ';\n');
console.log(fs.statSync(MINI + '/images/demo-page.jpg').size, '字节', boxes.length, '处');
