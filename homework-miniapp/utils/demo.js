/** 示例作业：没有作业照片时（新用户、审核员）也能看批完什么样。只在本机跑，不联网、不保存、不计次数。
 *  和 api.js 里同名的函数同样的参数和返回，页面不用分两套写。 */
const D = require('./demo-data');
const F = require('./format');
const copy = (o) => JSON.parse(JSON.stringify(o));
const later = (v, ms) => new Promise((resolve) => setTimeout(() => resolve(copy(v)), ms || 0));
let state = {}, own = [];
const reset = () => { state = {}; own = []; };
const SAY = '这是示例，没有给这道题准备讲解。真的批改时，会照你改的马上写一段。';

/** 看过的改动（改判、弄懂、练习）只留在这次打开里 */
function current(i) {
  const s = state[i.id] || {}, verdict = s.verdict || i.verdict;
  return Object.assign({}, i, { verdict, student: s.student === undefined ? i.student : s.student, answer: s.answer === undefined ? i.answer : s.answer, done: !!s.done && verdict !== 'correct', userFixed: !!s.verdict || !!i.own });
}
const all = () => own.reduce((list, o) => { let at = 0; while (at < list.length && list[at].y0 < o.y1) at++; list.splice(at, 0, o); return list; }, D.items.slice());
const find = (id) => all().filter((i) => i.id === id)[0];
const set = (id, patch) => { state[id] = Object.assign({}, state[id], patch); };

function homework() {
  const items = all().map((i) => Object.assign(current(i), { practice: undefined, crop: undefined }));
  return later({ id: 'demo', childId: 0, title: D.title, demo: true, pages: [{ id: 'demo', pageNo: 1, image: D.image, width: D.width, height: D.height, status: 'done', explained: true, errorCode: '', review: null, items }] });
}
function item(id) {
  const i = find(id), s = state[id] || {};
  if (!i) return Promise.reject({ message: '示例已经关闭', status: 404 });
  const it = Object.assign(current(i), { practices: s.made ? [Object.assign({ id: 'p-' + id, result: s.result === undefined ? null : s.result }, i.practice)] : [], subject: '数学', explaining: false, strip: D.image });
  it.mistakeId = it.verdict === 'wrong' ? id : null;
  if (it.verdict === 'wrong' && (!it.cause || s.words || i.verdict === 'unsure')) Object.assign(it, { cause: SAY, hint: '', steps: [] });
  if (it.verdict === 'blank') Object.assign(it, { student: '', answer: '', cause: '', steps: [] });
  return later(it);
}
function fix(id, d) {
  if (!find(id)) return item(id);
  if (d.verdict === 'skip' && find(id).own) { own = own.filter((o) => o.id !== id); return later({ id, verdict: 'skip' }); }
  const p = { verdict: d.verdict, done: false };
  ['student', 'answer'].forEach((k) => { if (d[k] !== undefined) { p[k] = d[k]; p.words = true; } });
  set(id, p);
  return item(id);
}
/** 示例里没有 AI 帮着读题，补的一处就按填的显示 */
function add(page, d) {
  const x0 = Math.max(0, Math.min(890, d.x - 55)), y0 = Math.max(0, Math.min(960, d.y - 17)), box = { x0, y0, x1: x0 + 110, y1: y0 + 34 }, a = F.around(box, D.height / D.width), id = 'demo-own-' + Date.now();
  own = own.concat(Object.assign({ id, own: true, no: '', stem: '你补的一处', student: d.student || '', answer: d.answer || '', verdict: d.verdict, steps: [], crop: a.crop, stripRatio: a.ratio, stripBox: a.box }, box));
  return item(id);
}
const settle = (id, done) => { set(id, { done }); return later({}); };

module.exports = {
  reset, homework, item, fix, add, settle,
  explain: item,
  master: settle,
  practice: (id) => { if (!find(id).practice) return Promise.reject({ message: '示例里这道没有准备练习，换一道试试' }); set(id, { made: true }); return item(id).then((it) => later(it.practices[0], 600)); },
  practiced: (pid, right) => { set(pid.slice(2), { result: right ? 1 : 0, done: right }); return later({ done: right }); }
};
