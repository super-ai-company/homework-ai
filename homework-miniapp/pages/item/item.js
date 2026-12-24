const api = require('../../utils/api');
const F = require('../../utils/format');

Page({
  data: { it: null, mark: [], error: '', waiting: false, opened: 0, shown: {}, making: false },
  onLoad(q) { this.id = q.id; this.load(); },
  onUnload() { clearTimeout(this.timer); this.gone = true; },

  load() {
    return api.item(this.id).then((it) => {
      this.show(it);
      if (it.explaining) this.timer = setTimeout(() => this.load(), 1500);
    }).catch((e) => this.setData({ error: this.data.it ? '' : e.message }));
  },
  show(it) {
    if (this.gone) return;
    const b = it.stripBox;
    it.strip = api.fileUrl(it.strip);
    this.setData({ it, error: '', waiting: it.explaining && !it.cause && !it.hint, mark: [{ id: it.id, verdict: it.verdict, x0: b[0], y0: b[1], x1: b[2], y1: b[3] }] });
  },
  big() { wx.previewImage({ urls: [this.data.it.strip] }); },
  step() { this.setData({ opened: this.data.opened + 1 }); },
  allSteps() { this.setData({ opened: this.data.it.steps.length }); },
  answer(e) { this.setData({ shown: Object.assign({}, this.data.shown, { [e.currentTarget.dataset.id]: true }) }); },

  fix(e) { this.change(e.currentTarget.dataset.v); },
  wrongCall() {
    const v = this.data.it.verdict, options = v === 'correct' ? ['其实写错了'] : v === 'wrong' ? ['其实写对了'] : ['其实写对了', '其实写错了'];
    wx.showActionSheet({ alertText: '改了马上生效，也会帮我们批得更准', itemList: options, success: (r) => this.change(options[r.tapIndex] === '其实写对了' ? 'correct' : 'wrong') });
  },
  change(v) {
    api.fix(this.id, v).then((it) => {
      this.show(it);
      wx.showToast({ title: v === 'correct' ? '改成对了' : '已收进错题本', icon: 'none' });
      if (v === 'wrong' && !it.cause) this.explain();
    }).catch(F.toast);
  },
  explain() {
    this.setData({ waiting: true });
    api.explain(this.id).then((it) => this.show(it)).catch((e) => { this.setData({ waiting: false }); F.toast(e); });
  },
  practice() {
    if (this.data.making) return;
    this.setData({ making: true });
    api.practice(this.id).then((p) => this.setData({ making: false, 'it.practices': this.data.it.practices.concat(p) })).catch((e) => { this.setData({ making: false }); F.toast(e); });
  },
  master() {
    const it = this.data.it, next = !it.mastered;
    api.master(it.mistakeId, next).then(() => { this.setData({ 'it.mastered': next }); wx.showToast({ title: next ? '真棒，划掉一道' : '放回去了', icon: 'none' }); }).catch(F.toast);
  }
});
