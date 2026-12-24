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
  data: { demo: false, page: null, pages: [], cur: 0, n: {}, todo: [], done: 0, left: 0, perfect: false, busy: false, live: false, ratio: 1.4, error: '', fail: {}, zoomed: false, sending: false, essayOnly: false, slow: false, childName: '' },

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
      const pages = h.pages.map((p) => Object.assign(p, { image: h.demo ? p.image : api.fileUrl(p.image), todo: BUSY.indexOf(p.status) >= 0 ? 0 : p.items.filter(open).length }));
      const live = this.data.live || pages.some((p) => BUSY.indexOf(p.status) >= 0); // 进来就是批好的，不重放落笔动画
      const me = app.globalData.me, kid = me && me.children.find((c) => c.id === h.childId);
      if (h.title) wx.setNavigationBarTitle({ title: h.demo ? '示例作业' : F.math(h.title) });
      this.setData({ live, error: '', childName: kid ? kid.name : '孩子' });
      this.show(pages, this.data.cur);
      if (this.shown && pages.some((p) => BUSY.indexOf(p.status) >= 0)) this.timer = setTimeout(() => this.load(), 1100);
    }).catch((e) => {
      this.fails = (this.fails || 0) + 1;
      if (!this.data.page || e.status === 404) this.setData({ error: e.message, page: null });
      else if (this.shown && this.data.busy) this.timer = setTimeout(() => this.load(), Math.min(8000, 1500 * this.fails)); // 批改中断网：慢慢重试，不打断
    });
  },
  show(pages, cur) {
    const p = pages[cur], n = { correct: 0, wrong: 0, blank: 0, unsure: 0, checking: 0, all: p.items.length };
    p.items.forEach((i) => { n[i.verdict]++; });
    const todo = p.items.filter((i) => TAG[i.verdict]).map((i) => ({
      id: i.id, verdict: i.verdict, tag: TAG[i.verdict], no: i.no, stem: F.math(i.stem), student: F.math(i.student), answer: F.math(i.answer), done: i.done,
      line: F.math(i.verdict === 'blank' ? i.hint : i.cause || i.note)
    }));
    const busy = BUSY.indexOf(p.status) >= 0, done = todo.filter((i) => i.done).length;
    if (this.data.busy && !busy && cur === this.data.cur && wx.vibrateShort) wx.vibrateShort({ type: 'light' });
    this.setData({
      pages, cur, page: p, n, todo, busy, done, left: pages.reduce((s, x) => s + x.todo, 0), perfect: !busy && p.status === 'done' && !p.review && n.correct > 0 && done === todo.length, slow: busy && !!p.errorCode, essayOnly: !!p.review && !n.correct && !n.blank && !n.unsure, ratio: p.height / p.width,
      fail: p.status === 'failed' ? FAIL[p.errorCode] || { title: '这次没批成', tip: '再批一次不会另扣次数', retry: true } : {}
    });
  },
  turn(e) { this.show(this.data.pages, e.currentTarget.dataset.i); },
  zoom() { this.setData({ zoomed: !this.data.zoomed }); },
  open(e) { this.go(e.currentTarget.dataset.id); },
  /** 点「错 4」跳到列表里第一处还没弄懂的 */
  jump(e) {
    const same = this.data.todo.filter((i) => i.verdict === e.currentTarget.dataset.v), hit = same.filter((i) => !i.done)[0] || same[0];
    if (hit) wx.pageScrollTo({ selector: '#it-' + hit.id, offsetTop: -12, duration: 260 });
  },
  /** 从第一处还没弄懂的开始，一处一处往下看；这页看完接着看别的页 */
  walk() {
    const d = this.data, first = [d.page].concat(d.pages).reduce((f, p) => f || p.items.filter(open)[0], null);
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

/** 还要看的：不是对的，也还没弄懂 */
function open(i) { return i.verdict !== 'correct' && !i.done; }
