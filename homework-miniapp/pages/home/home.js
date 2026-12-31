const api = require('../../utils/api');
const F = require('../../utils/format');
const steps = require('../../utils/steps');
const app = getApp();
const PAGE = 20;
// 示范作业上每个答案的位置（千分比），与 images/demo-sheet.jpg 对应
const DEMO = [['correct', 240, 125, 315, 225], ['correct', 212, 345, 286, 445], ['correct', 284, 565, 392, 660], ['correct', 212, 785, 278, 880], ['wrong', 666, 125, 742, 225], ['correct', 660, 345, 694, 445], ['correct', 666, 565, 768, 660], ['correct', 666, 785, 732, 880]]
  .map((d, i) => ({ id: i + 1, verdict: d[0], x0: d[1], y0: d[2], x1: d[3], y1: d[4] }));

Page({
  // paper：最上面那张纸放什么。blank 还不知道 / demo 示范作业 / pick 孩子没弄懂的一道 / clear 都弄懂了
  data: { navTop: 24, navH: 40, child: null, list: [], loading: true, error: '', more: false, left: 99, paper: 'blank', demo: [], note: false, pick: {}, mastered: 0, swapping: false, choosing: false, kids: [] },

  onLoad() {
    const win = wx.getWindowInfo(), cap = wx.getMenuButtonBoundingClientRect();
    this.skip = 0;
    this.setData({ navTop: cap.top || win.statusBarHeight || 24, navH: cap.height || 32 });
    if (!app.globalData.childId) this.sample();
  },
  onShow() { this.away = false; this.load(); },
  onHide() { this.away = true; clearTimeout(this.poll); },
  onUnload() { clearTimeout(this.poll); clearTimeout(this.t1); clearTimeout(this.t2); },
  onPullDownRefresh() { this.load().then(() => wx.stopPullDownRefresh()); },

  load() {
    clearTimeout(this.poll);
    const run = this.run = (this.run || 0) + 1; // 换了孩子、又刷新过，前一次的结果就不要了
    const limit = Math.max(PAGE, this.data.list.length); // 已经翻出来的更早记录不收回去
    return api.home(app.globalData.childId, limit, this.skip).then((h) => {
      if (run !== this.run) return;
      this.fails = 0;
      const me = app.take(h.me), c = app.child(), rows = h.homeworks;
      this.setData({ child: c && Object.assign({ gradeName: F.gradeName(c.grade) }, c), left: Math.max(0, me.dailyPages - me.usedPages), list: rows.map(view), loading: false, error: '', more: rows.length === limit });
      this.show(h.pick, rows.some((r) => !(r.waiting > 0) && r.failed < r.pages));
      this.more = rows.some((r) => r.waiting > 0 || r.looking > 0);
      if (this.more && !this.away) this.poll = setTimeout(() => this.load(), 4000);
    }).catch((e) => {
      if (run !== this.run) return;
      if (this.more && !this.away) { this.fails = (this.fails || 0) + 1; this.poll = setTimeout(() => this.load(), Math.min(20000, 4000 * this.fails)); }
      this.setData({ loading: false, error: e.message, child: this.data.child || app.child() });
    });
  },
  show(p, any) {
    const i = p.item;
    if (i) {
      const b = i.stripBox;
      this.queue = p.queue;
      this.setData({ paper: 'pick', pick: { id: i.id, strip: api.fileUrl(i.strip), ratio: i.stripRatio, open: p.open, name: i.kind === 'essay' ? i.student + ' → ' + i.answer : i.knowledge || i.subject || '这道题', mark: [{ id: i.id, verdict: 'wrong', x0: b[0], y0: b[1], x1: b[2], y1: b[3] }] } });
    } else if (any) this.setData({ paper: 'clear', mastered: p.mastered });
    else this.sample();
  },
  /** 新用户：先看红笔一处一处批一张示范作业 */
  sample() {
    if (this.data.paper === 'demo') return;
    this.setData({ paper: 'demo' });
    this.t1 = setTimeout(() => this.setData({ demo: DEMO }), 350);
    this.t2 = setTimeout(() => this.setData({ note: true }), 1750);
  },
  touchPaper() {
    if (this.data.paper === 'pick') { steps.start(this.queue, 'home'); wx.navigateTo({ url: '/pages/item/item?id=' + this.data.pick.id }); } else if (this.data.paper === 'demo') this.example();
  },
  swap() {
    if (this.data.swapping) return;
    this.setData({ swapping: true });
    const child = this.data.child.id;
    api.pick(child, ++this.skip).then((p) => { if (child === app.globalData.childId) this.show(p, true); }).catch(F.toast).then(() => this.setData({ swapping: false }));
  },
  example() { wx.navigateTo({ url: '/pages/result/result?id=demo' }); },

  next() {
    const list = this.data.list, child = app.globalData.childId, last = list[list.length - 1].id;
    api.homeworks(child, last)
      .then((rows) => { const now = this.data.list; if (child === app.globalData.childId && now.length && now[now.length - 1].id === last) this.setData({ list: now.concat(rows.map(view)), more: rows.length === PAGE }); }).catch(F.toast);
  },
  camera() { app.shoot('camera'); },
  album() { app.shoot('album'); },
  open(e) { wx.navigateTo({ url: '/pages/result/result?id=' + e.currentTarget.dataset.id }); },

  pickChild() {
    const me = app.globalData.me;
    if (!me || !me.children.length) { wx.navigateTo({ url: '/pages/child/child' }); return; }
    const kids = me.children.map((c) => ({ key: c.id, text: c.name, sub: F.gradeName(c.grade) + (c.mistakes ? '，' + c.mistakes + ' 道没弄懂' : ''), on: c.id === app.globalData.childId }));
    if (kids.length < 5) kids.push({ key: 'add', text: '添加孩子', tone: 'red' });
    wx.hideTabBar({ animation: true });
    this.setData({ choosing: true, kids });
  },
  unpick() { this.setData({ choosing: false }); wx.showTabBar({ animation: true }); },
  choose(e) {
    const key = e.detail.key;
    this.unpick();
    if (key === 'add') { wx.navigateTo({ url: '/pages/child/child' }); return; }
    if (key === app.globalData.childId) return;
    app.setChild(key);
    this.skip = 0;
    this.setData({ list: [], loading: true, paper: 'blank', pick: {}, child: app.child() && Object.assign({ gradeName: F.gradeName(app.child().grade) }, app.child()) });
    this.load();
  },
  onShareAppMessage() { return { title: '作业拍一张，红笔帮你批', path: '/pages/home/home', imageUrl: '/images/share.jpg' }; }
});

function view(r) {
  const c = r.counts, all = c.wrong + c.blank + c.unsure, todo = all - c.done;
  let state = 'perfect';
  if (r.waiting > 0) state = 'busy';
  else if (r.failed >= r.pages) state = 'failed';
  else if (todo > 0) state = '';
  else if (r.looking > 0) state = 'looking'; // 第一遍都对，先别说「全对」
  else if (r.failed > 0) state = 'part'; // 有的页没批成，也不能说「全对」
  else if (all) state = 'settled';
  else if (r.essays > 0) state = 'essay'; // 有作文点评就提示去看，别被「全对」盖住
  else if (!c.correct) state = 'none';
  else if (r.unlooked > 0) state = 'once';
  return { id: r.id, title: F.math(r.title), subject: r.subject || '', bad: r.failed, pages: r.pages, when: F.when(r.createdAt), image: api.fileUrl(r.image), todo, state };
}
