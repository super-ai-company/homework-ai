/** 示例作业：没有作业照片时（新用户、审核员）也能看批完什么样。只在本机跑，不联网、不保存、不计次数。
 *  和 api.js 里同名的函数同样的参数和返回，页面不用分两套写。 */
const D = require('./demo-data');
const copy = (o) => JSON.parse(JSON.stringify(o));
const later = (v, ms) => new Promise((resolve) => setTimeout(() => resolve(copy(v)), ms || 0));
let state = {};
const reset = () => { state = {}; };

/** 看过的改动（改判、弄懂、练习）只留在这次打开里 */
function current(i) {
  const s = state[i.id] || {}, verdict = s.verdict || i.verdict;
  return Object.assign({}, i, { verdict, done: !!s.done && verdict !== 'correct', userFixed: !!s.verdict });
}
const find = (id) => D.items.filter((i) => i.id === id)[0];
const set = (id, patch) => { state[id] = Object.assign({}, state[id], patch); };

function homework() {
  const items = D.items.map((i) => Object.assign(current(i), { practice: undefined, crop: undefined }));
  return later({ id: 'demo', childId: 0, title: D.title, demo: true, pages: [{ id: 'demo', pageNo: 1, image: D.image, width: D.width, height: D.height, status: 'done', explained: true, errorCode: '', review: null, items }] });
}
function item(id) {
  const i = find(id), s = state[id] || {};
  if (!i) return Promise.reject({ message: '示例已经关闭', status: 404 });
  const it = Object.assign(current(i), { practices: s.made ? [Object.assign({ id: 'p-' + id, result: s.result === undefined ? null : s.result }, i.practice)] : [], subject: '数学', explaining: false, strip: D.image });
  it.mistakeId = it.verdict === 'wrong' ? id : null;
  if (it.verdict === 'wrong' && !it.cause) it.cause = '这是示例，没有给这道题准备讲解。真的批改时，改成「写错了」会马上补一段。';
  return later(it);
}
const fix = (id, verdict) => { set(id, { verdict, done: false }); return item(id); };
const settle = (id, done) => { set(id, { done }); return later({}); };

module.exports = {
  reset, homework, item, fix, settle,
  explain: item,
  master: settle,
  practice: (id) => { if (!find(id).practice) return Promise.reject({ message: '示例里这道没有准备练习，换一道试试' }); set(id, { made: true }); return item(id).then((it) => later(it.practices[0], 600)); },
  practiced: (pid, right) => { set(pid.slice(2), { result: right ? 1 : 0, done: right }); return later({ done: right }); }
};
