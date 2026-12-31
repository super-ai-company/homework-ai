const api = require('../../utils/api');
const demo = require('../../utils/demo');
const F = require('../../utils/format');
const steps = require('../../utils/steps');
const NEXT = { result: '看完了，回到照片', mistakes: '看完了，回到错题本', home: '看完了' };

Page({
  data: { it: null, doubt: false, pos: { one: true }, can: false, canMore: true, mark: [], error: '', waiting: false, opened: 0, shown: {}, making: false, fixing: false, saving: false, pic: null, turn: 0, end: '看完了' },
  onLoad(q) { this.go(q.id); },
  onShow() { if (this.away && this.data.it && this.data.it.explaining) this.load(); this.away = false; },
  onHide() { this.away = true; clearTimeout(this.timer); },
  onUnload() { clearTimeout(this.timer); this.id = ''; },

  /** 换到一道题。上一处、下一处都在这一页里换，不用退回去再点 */
  go(id) {
    clearTimeout(this.timer);
    this.id = String(id);
    this.src = this.id.indexOf('demo') === 0 ? demo : api;
    const pos = steps.around(id), ahead = this.ahead && this.ahead.id === this.id ? this.ahead : null;
    this.ahead = null;
    wx.setNavigationBarTitle({ title: pos.one ? '讲解' : '讲解 ' + pos.no + '/' + pos.all });
    this.setData({ pos, end: NEXT[pos.from] || '看完了', error: '', opened: 0, shown: {}, making: false, waiting: false, fixing: false, it: null }); // 屏上不留上一道，免得改到别的题上
    if (ahead && ahead.it) { this.show(ahead.it); if (!this.follow(ahead.it)) this.peek(); return Promise.resolve(); }
    return this.load(ahead && ahead.p);
  },
  load(ready) {
    const id = this.id, get = () => this.src.item(id);
    return (ready && ready.then ? ready.catch(get) : get()).then((it) => {
      if (id !== this.id) return;
      this.fails = 0;
      this.show(it);
      if (!this.follow(it)) this.peek();
    }).catch((e) => {
      if (id !== this.id) return;
      const it = this.data.it;
      if (!it || e.status === 404) this.setData({ error: e.message, it: null });
      else if (it.explaining && !this.away) { this.fails = (this.fails || 0) + 1; this.timer = setTimeout(() => this.load(), Math.min(8000, 1500 * this.fails)); } // 等讲解时断网：慢慢重试
    });
  },
  again() { this.setData({ error: '' }); this.load(); },
  /** 讲解还在写，过一会儿再来看 */
  follow(it) {
    clearTimeout(this.timer);
    if (it.explaining && !this.away) this.timer = setTimeout(() => this.load(), 1500);
    return it.explaining;
  },
  /** 先把下一处取回来，点「下一处」时不用等 */
  peek() {
    const next = this.data.pos.next;
    if (!next || (this.ahead && this.ahead.id === String(next))) return;
    const ahead = { id: String(next), p: this.src.item(next) };
    ahead.p.then((it) => { ahead.it = it; }, () => {});
    this.ahead = ahead;
  },
  show(it) {
    if (!this.id || String(it.id) !== this.id) return;
    const b = it.stripBox, fresh = !this.data.it || String(this.data.it.id) !== this.id;
    it.strip = this.src === demo ? it.strip : api.fileUrl(it.strip);
    ['stem', 'student', 'answer', 'cause', 'hint'].forEach((k) => { it[k] = F.math(it[k]); });
    it.steps = it.steps.map(F.math);
    it.practices = it.practices.map(sum);
    this.setData({
      it, error: '', doubt: it.errorType === '请再核对', can: !(it.explaining && !it.cause && !it.hint) && (it.verdict === 'blank' || (it.verdict === 'wrong' && !!it.mistakeId)), waiting: it.explaining && !it.cause && !it.hint, canMore: more(it.practices), turn: fresh ? 1 - this.data.turn : this.data.turn,
      mark: [{ id: it.id, verdict: it.verdict, x0: b[0], y0: b[1], x1: b[2], y1: b[3] }]
    });
    if (fresh) wx.pageScrollTo({ scrollTop: 0, duration: 0 });
  },
  prev() { if (this.data.pos.prev) this.go(this.data.pos.prev); },
  next() {
    if (this.data.pos.next) this.go(this.data.pos.next);
    else wx.navigateBack({ fail: () => wx.switchTab({ url: '/pages/home/home' }) });
  },
  big() { if (this.src !== demo) wx.previewImage({ urls: [this.data.it.strip] }); },
  step() { this.setData({ opened: this.data.opened + 1 }); },
  allSteps() { this.setData({ opened: this.data.it.steps.length }); },

  /** 会了 / 补好了；再点一次放回去 */
  toggle() {
    const it = this.data.it, next = !it.done, id = this.id;
    if (this.saving) return;
    this.saving = true;
    (it.verdict === 'blank' ? this.src.settle(id, next) : this.src.master(it.mistakeId, next)).then(() => {
      if (id === this.id) this.setData({ 'it.done': next });
      if (next && wx.vibrateShort) wx.vibrateShort({ type: 'light' });
      wx.showToast({ title: !next ? '放回去了' : it.verdict === 'blank' ? '好，这处补上了' : '真棒，划掉一道', icon: 'none' });
    }).catch(F.toast).then(() => { this.saving = false; });
  },

  fix(e) { this.change({ detail: { verdict: e.currentTarget.dataset.v } }); },
  edit() { const it = this.data.it; this.setData({ fixing: true, pic: { src: it.strip, crop: it.crop || [], ratio: it.stripRatio, box: it.stripBox } }); },
  unfix() { this.setData({ fixing: false }); },
  /** 改完以家长的为准，讲解照着重写 */
  change(e) {
    const id = this.id, d = e.detail;
    if (this.data.saving || !this.data.it || String(this.data.it.id) !== id) return; // 只改屏上这一道
    this.setData({ saving: true });
    this.src.fix(id, d).then((it) => {
      if (id !== this.id) return;
      this.setData({ fixing: false });
      wx.showToast({ title: F.fixed(d.verdict), icon: 'none' });
      if (d.verdict === 'skip') { const next = this.data.pos.next; steps.drop(id); if (next) this.go(next); else this.next(); return; }
      this.show(it);
      this.follow(it);
    }).catch(F.toast).then(() => this.setData({ saving: false }));
  },
  explain() {
    const id = this.id;
    this.setData({ waiting: true });
    this.src.explain(id).then((it) => { if (id === this.id) { this.show(it); this.follow(it); } }).catch((e) => { if (id === this.id) this.setData({ waiting: false }); F.toast(e); });
  },

  practice() {
    const id = this.id;
    if (this.data.making) return;
    this.setData({ making: true });
    this.src.practice(id).then((p) => { if (id === this.id) { const list = this.data.it.practices.concat(sum(p)); this.setData({ making: false, 'it.practices': list, canMore: more(list) }); } })
      .catch((e) => { if (id === this.id) this.setData({ making: false }); F.toast(e); });
  },
  answer(e) { this.setData({ shown: Object.assign({}, this.data.shown, { [e.currentTarget.dataset.id]: true }) }); },
  /** 对完答案自己说：做对了就把原题划掉，没做对就把步骤全部展开再看一遍 */
  judge(e) {
    const d = e.currentTarget.dataset, right = !!d.r, id = this.id;
    this.src.practiced(d.id, right).then(() => {
      if (id !== this.id) return;
      const it = this.data.it;
      const list = it.practices.map((p) => (p.id === d.id ? Object.assign({}, p, { result: right ? 1 : 0, asked: true }) : p));
      this.setData({ 'it.practices': list, canMore: more(list), 'it.done': right, opened: right ? this.data.opened : it.steps.length });
      if (right && wx.vibrateShort) wx.vibrateShort({ type: 'light' });
      wx.showToast({ title: right ? '真棒，原题划掉了' : '没关系，步骤都展开了，再看一遍', icon: 'none', duration: 2200 });
    }).catch(F.toast);
  }
});

/** 上一道对完答案，才出下一道；一道错题最多练 5 次 */
function more(list) { return !list.length || (list.length < 5 && list[list.length - 1].asked); }
function sum(p) { return Object.assign({}, p, { stem: F.math(p.stem), answer: F.math(p.answer), steps: p.steps.map(F.math), asked: p.result === 0 || p.result === 1 }); }
