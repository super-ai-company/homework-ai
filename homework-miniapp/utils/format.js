const GRADES = ['一年级', '二年级', '三年级', '四年级', '五年级', '六年级', '初一', '初二', '初三'];
const pad = (n) => (n < 10 ? '0' + n : '' + n);

/** 服务端给的是北京时间 2026-12-24T22:30:00，自己拆，避开 iOS 的日期解析差异 */
function when(s) {
  const m = /^(\d+)-(\d+)-(\d+)T(\d+):(\d+)/.exec(s || '');
  if (!m) return '';
  const now = new Date(Date.now() + (new Date().getTimezoneOffset() + 480) * 60000);
  const days = Math.round((new Date(now.getFullYear(), now.getMonth(), now.getDate()) - new Date(+m[1], m[2] - 1, +m[3])) / 86400000);
  if (days === 0) return '今天 ' + pad(+m[4]) + ':' + m[5];
  if (days === 1) return '昨天';
  return (+m[1] === now.getFullYear() ? '' : m[1] + '年') + (+m[2]) + '月' + (+m[3]) + '日';
}

const NUM = '[0-9０-９a-zA-Z)）\\]²³%％°.…]', NEXT = '[0-9０-９a-zA-Z(（\\[{√_?？]';
const SIGN = { '-': '−', '－': '−', '–': '−', '＝': '=', '＋': '+' };
const OPS = new RegExp('(' + NUM + ')\\s*([+×÷=≈<>＝＋]|[-－−–])\\s*(?=' + NEXT + '|$)', 'g');
/** 算式排成课本的样子：52-28= → 52 − 28 =。只动运算符号，不碰 2026-12-24、a-b 这类连写。 */
function math(s) {
  const t = s === undefined || s === null ? '' : String(s);
  if (!/[=＝≈<>×÷＋+]/.test(t) || /[a-zA-Z]{2,}-[a-zA-Z]|\d{4}-\d{1,2}-\d{1,2}/.test(t)) return t;
  let out = t.replace(OPS, (_, a, op) => a + ' ' + (SIGN[op] || op) + ' ');
  out = out.replace(/(\S?)\s*([=≈])\s*[-－–−](?=\d)/g, (_, a, e) => (a ? a + ' ' : '') + e + ' −').replace(/^=\s*(?=\S)/, '= ');
  return out.replace(/ {2,}/g, ' ').trim();
}

/** 整页图上框出这一处和它四周，给截图组件用。ratio = 整页的高 / 宽 */
function around(it, ratio) {
  const w = it.x1 - it.x0 > 300 ? 1000 : 620, h = Math.min(1000, Math.max(Math.round(w * 0.3 / ratio), it.y1 - it.y0 + 40));
  const keep = (v, size) => Math.round(Math.max(0, Math.min(1000 - size, v)));
  const x = keep((it.x0 + it.x1) / 2 - w * 0.6, w), y = keep((it.y0 + it.y1) / 2 - h / 2, h); // 题目多在左边，左边多留一点
  return { crop: [x, y, x + w, y + h], ratio: h * ratio / w, box: [(it.x0 - x) / w, (it.y0 - y) / h, (it.x1 - x) / w, (it.y1 - y) / h].map((v) => Math.round(v * 1000)) };
}

/** 改完说一句结果 */
const fixed = (v, added) => (v === 'skip' ? '去掉了' : v === 'wrong' ? '收进错题本了，正在写讲解' : added ? '补上了' : v === 'blank' ? '改成没写了' : '改成对了');

function toast(err, fallback) {
  wx.showToast({ title: (err && err.message) || fallback || '出了点问题，请再试一次', icon: 'none', duration: 2600 });
}
function confirm(title, content, confirmText) {
  return new Promise((resolve) => wx.showModal({ title, content, confirmText: confirmText || '确定', confirmColor: '#D9281E', success: (r) => resolve(!!r.confirm), fail: () => resolve(false) }));
}
/** 下载服务端生成的文件，返回本地路径 */
function download(url) {
  return new Promise((resolve, reject) => wx.downloadFile({
    url, timeout: 40000,
    success: (r) => (r.statusCode === 200 ? resolve(r.tempFilePath) : reject({ message: '生成失败，请再试一次' })),
    fail: () => reject({ message: '网络没连上，请检查后再试' })
  }));
}
module.exports = { around, fixed, download, GRADES, gradeName: (g) => GRADES[g - 1] || '', when, math, toast, confirm };
