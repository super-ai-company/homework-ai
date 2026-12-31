const api = require('../../utils/api');
const demo = require('../../utils/demo');
const F = require('../../utils/format');
const steps = require('../../utils/steps');
const app = getApp();
const TAG = { wrong: '错', blank: '没写', unsure: '请看一眼' };
const BUSY = ['pending', 'grading', 'explaining'];
const FAIL = {
  BLURRY: { title: '照片看不清', tip: '光线亮一点，手机放平，再拍一张' },
  NOT_HOMEWORK: { title: '没找到作业内容', tip: '请拍写完的作业，整页都拍进来' }
};

Page({
  data: { demo: false, page: null, pages: [], cur: 0, n: {}, todo: [], done: 0, left: 0, perfect: false, busy: false, live: false, ratio: 1.4, error: '', fail: {}, zoomed: false, sending: false, essayOnly: false, slow: false, childName: '',
    editing: false, inked: false, fixing: false, saving: false, spot: null, pic: null, fixed: 0, says: '' },

  onLoad(q) {
    const isDemo = q.id === 'demo';
    this.id = q.id;
    this.src = isDemo ? demo : api;
    if (isDemo) demo.reset();
    this.setData({ demo: isDemo, live: isDemo });
  },
  onShow() { this.shown = true; this.load(); },
  onHide() { this.shown = false; clearTimeout(this.timer); },
  onUnload() { this.shown = false; clearTimeout(this.timer); },

  load() {
    clearTimeout(this.timer);
    return this.src.homework(this.id).then((h) => {
      this.fails = 0;
      const pages = h.pages.map((p) => {
        const all = p.items; // 去掉的记号平时不出现，只有改批改时看得到、放得回来
        p.items = all.filter((i) => i.verdict !== 'skip');
        return Object.assign(p, { all, image: h.demo ? p.image : api.fileUrl(p.image), todo: BUSY.indexOf(p.status) >= 0 ? 0 : p.items.filter(open).length });
      });
      const live = this.data.live || pages.some((p) => BUSY.indexOf(p.status) >= 0); // 进来就是批好的，不重放落笔动画
      const me = app.globalData.me, kid = me && me.children.find((c) => c.id === h.childId);
      if (h.title && this.shown) wx.setNavigationBarTitle({ title: h.demo ? '示例作业' : F.math(h.title) });
      this.setData({ live, error: '', childName: kid ? kid.name : '孩子' });
      this.show(pages, this.data.cur);
      const busy = pages.some((p) => BUSY.indexOf(p.status) >= 0);
      this.more = busy || pages.some((p) => p.look === 'doing' || p.items.some((i) => i.writing)); // 哪一页还有没做完的都算，不只看眼前这页
      if (this.shown && this.more) this.timer = setTimeout(() => this.load(), busy ? 1100 : 2500); // 在再细看一遍，或改过的题讲解还在写
    }).catch((e) => {
      this.fails = (this.fails || 0) + 1;
      if (!this.data.page || e.status === 404) this.setData({ error: e.message, page: null });
      else if (this.shown && this.more) this.timer = setTimeout(() => this.load(), Math.min(8000, 1500 * this.fails)); // 批改中断网：慢慢重试，不打断
    });
  },
  show(pages, cur) {
    const p = pages[cur], n = { correct: 0, wrong: 0, blank: 0, unsure: 0, checking: 0, all: p.items.length };
    p.items.forEach((i) => { n[i.verdict]++; });
    const todo = p.items.filter((i) => TAG[i.verdict]).map((i) => ({
      id: i.id, verdict: i.verdict, tag: TAG[i.verdict], no: i.no, stem: F.math(i.stem) || (i.writing ? '正在读这道题' : '照片上你补的这一处'), student: F.math(i.student), answer: F.math(i.answer), done: i.done,
      writing: i.writing, by: i.own ? '你补的' : i.userFixed ? '你改的' : '', line: i.writing ? '正在写讲解' : F.math(i.verdict === 'blank' ? i.hint : i.cause || i.note)
    }));
    const busy = BUSY.indexOf(p.status) >= 0, done = todo.filter((i) => i.done).length;
    if (this.data.busy && !busy && cur === this.data.cur && wx.vibrateShort) wx.vibrateShort({ type: 'light' });
    const fixed = p.all.filter((i) => i.userFixed).length, looking = p.look === 'doing';
    this.setData({
      says: says(p, fixed),
      pages, cur, page: p, n, todo, busy, done, fixed, left: pages.reduce((s, x) => s + x.todo, 0), perfect: !busy && !looking && p.look !== 'failed' && p.status === 'done' && !p.review && n.correct > 0 && done === todo.length, slow: busy && !!p.errorCode, essayOnly: !!p.review && !n.correct && !n.blank && !n.unsure, ratio: p.height / p.width,
      fail: p.status === 'failed' ? FAIL[p.errorCode] || { title: '这次没批成', tip: '再批一次不会另扣次数', retry: true } : {}
    });
  },
  turn(e) { this.show(this.data.pages, e.currentTarget.dataset.i); },
  zoom() { this.setData({ zoomed: !this.data.zoomed }); },

  // ---- 改批改：点记号就改，点空白处补一处；AI 没批成的页也能这样自己批
  edit() { this.setData({ editing: true, inked: false }); setTimeout(() => this.setData({ inked: true }), 300); }, // 原有的记号不重放落笔，改过的才写给他看
  editDone() { this.setData({ editing: false }); },
  touch(e) { const it = this.data.page.all.find((i) => i.id === e.detail.id); if (it) this.aim(it); },
  poke(e) {
    const t = (e.changedTouches && e.changedTouches[0]) || {};
    this.createSelectorQuery().select('#sheet').boundingClientRect((r) => { // 放大、拖动之后的真实位置
      if (!r || !r.width || t.clientX === undefined) return;
      const x = Math.round((t.clientX - r.left) * 1000 / r.width), y = Math.round((t.clientY - r.top) * 1000 / r.height), p = this.data.page;
      if (x < 0 || y < 0 || x > 1000 || y > 1000) return;
      const far = (i) => Math.hypot(x - (i.x0 + i.x1) / 2, y - (i.y0 + i.y1) / 2), near = p.all.filter((i) => x > i.x0 - 12 && x < i.x1 + 12 && y > i.y0 - 8 && y < i.y1 + 8).sort((a, b) => far(a) - far(b))[0];
      const x0 = Math.max(0, Math.min(890, x - 55)), y0 = Math.max(0, Math.min(960, y - 17));
      this.aim(near || { x, y, x0, y0, x1: x0 + 110, y1: y0 + 34, verdict: '', student: '', answer: '', kind: p.review ? 'essay' : '' });
    }).exec();
  },
  aim(it) { this.setData({ fixing: true, spot: it, pic: Object.assign({ src: this.data.page.image }, F.around(it, this.data.ratio)) }); },
  unaim() { this.setData({ fixing: false }); },
  saveFix(e) {
    const d = e.detail, it = this.data.spot;
    if (this.data.saving) return;
    this.setData({ saving: true });
    (it.id ? this.src.fix(it.id, d) : this.src.add(this.data.page.id, Object.assign({ x: it.x, y: it.y }, d))).then(() => {
      this.setData({ fixing: false });
      if (wx.vibrateShort) wx.vibrateShort({ type: 'light' });
      wx.showToast({ title: F.fixed(d.verdict, !it.id), icon: 'none' });
      return this.load();
    }).catch(F.toast).then(() => this.setData({ saving: false }));
  },

  open(e) { this.go(e.currentTarget.dataset.id); },
  /** 点「错 4」跳到列表里第一处还没弄懂的 */
  jump(e) {
    const same = this.data.todo.filter((i) => i.verdict === e.currentTarget.dataset.v), hit = same.filter((i) => !i.done)[0] || same[0];
    if (hit) wx.pageScrollTo({ selector: '#it-' + hit.id, offsetTop: -12, duration: 260 });
  },
  /** 从第一处还没弄懂的开始，一处一处往下看；这页看完接着看别的页 */
  walk() {
    const d = this.data, first = [d.page].concat(d.pages).reduce((f, p) => f || (BUSY.indexOf(p.status) >= 0 ? null : p.items.filter(open)[0]), null); // 还在批的页先不看
    if (first) this.go(first.id);
  },
  pick(e) {
    const it = this.data.page.items.find((i) => i.id === e.detail.id);
    if (it.verdict === 'checking') { wx.showToast({ title: '这处还在核对', icon: 'none' }); return; }
    this.go(it.id);
  },
  go(id) {
    steps.start(this.data.pages.reduce((all, p) => all.concat(BUSY.indexOf(p.status) >= 0 ? [] : p.items.filter((i) => TAG[i.verdict]).map((i) => i.id)), []), 'result');
    wx.navigateTo({ url: '/pages/item/item?id=' + id });
  },
  /** 服务端把红笔画进照片，交给微信的图片菜单：可以发给老师，也可以存相册 */
  send() {
    if (this.data.sending) return;
    this.setData({ sending: true });
    api.exportPage(this.data.page.id).then((r) => F.download(api.fileUrl(r.url))).then((path) => wx.showShareImageMenu({ path, fail: (e) => { if (!/cancel/.test(e.errMsg || '')) wx.previewImage({ urls: [path] }); } }))
      .catch(F.toast).then(() => this.setData({ sending: false }));
  },
  mine() { wx.switchTab({ url: '/pages/home/home', success: () => app.shoot('camera') }); },
  retry() { api.retryPage(this.data.page.id).then(() => this.load()).catch(F.toast); },
  again() {
    wx.showActionSheet({ itemList: ['拍照', '从相册选'], success: (r) => app.shoot(r.tapIndex ? 'album' : 'camera') });
  },
  del() {
    F.confirm('删除这次作业？', '照片、批改和这次收进错题本的题都会删掉，不能恢复。', '删除').then((ok) => {
      if (ok) api.deleteHomework(this.id).then(() => wx.navigateBack({ fail: () => wx.switchTab({ url: '/pages/home/home' }) })).catch(F.toast);
    });
  },
  onShareAppMessage() { return { title: '作业拍一张，红笔帮你批', path: '/pages/home/home', imageUrl: '/images/share.jpg' }; }
});

/** 照片下面那句话：批到哪一步了，谁说了算 */
function says(p, fixed) {
  if (p.look === 'doing') return '正在再细看一遍';
  if (fixed) return '你改过 ' + fixed + ' 处，听你的';
  if (p.look === 'failed') return '没细看成，请自己核一下';
  if (p.look === 'done' && p.found) return '细看后补改了 ' + p.found + ' 处';
  return 'AI 也会看走眼，你说了算';
}
/** 还要看的：不是对的，也还没弄懂 */
function open(i) { return i.verdict !== 'correct' && !i.done; }
