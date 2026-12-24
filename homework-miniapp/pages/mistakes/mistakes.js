const api = require('../../utils/api');
const F = require('../../utils/format');
const steps = require('../../utils/steps');
const app = getApp();
const PAGE = 20;

Page({
  data: { child: null, list: [], weak: [], subjects: [], open: 0, printable: 0, done: 0, week: {}, printing: false, mastered: false, subject: '', knowledge: '', loading: true, ready: false, more: false, error: '' },
  onShow() { this.load(); },
  onPullDownRefresh() { this.keep = false; this.load().then(() => wx.stopPullDownRefresh()); },

  load() {
    const run = this.run = (this.run || 0) + 1; // 连着换筛选条件时，只认最后一次的结果
    return app.refresh().then(() => {
      const c = app.child(), d = this.data;
      if (!c) { this.setData({ child: null, list: [], weak: [], subjects: [], open: 0, printable: 0, loading: false, ready: true, error: '' }); return null; }
      if (d.child && d.child.id !== c.id) { this.keep = false; this.setData({ list: [], subject: '', knowledge: '' }); }
      this.setData({ child: c });
      const limit = this.keep ? Math.max(PAGE, d.list.length) : PAGE;
      return this.fetch(0, limit).then((r) => {
        if (run !== this.run) return;
        let list = r.list.map(view);
        // 刚划掉的留在原地，能反悔，页面也不跳；换筛选、下拉刷新后才收走
        if (this.keep) list = list.concat(this.data.list.filter((x) => x.done === !this.data.mastered && !list.some((y) => y.id === x.id))).sort((x, y) => y.id - x.id);
        this.keep = true;
        this.setData({ list, weak: r.weak.map((w) => Object.assign({ key: w.subject + w.knowledge }, w)), subjects: r.subjects, open: r.open, printable: r.printable, done: r.mastered, week: r.week, more: r.list.length === limit, loading: false, ready: true, error: '' });
      });
    }).catch((e) => {
      if (run !== this.run) return;
      this.setData({ loading: false, error: this.data.list.length ? '' : e.message });
      if (this.data.list.length) F.toast(e);
    });
  },
  fetch(before, limit) {
    const d = this.data;
    return api.mistakes({ childId: d.child.id, subject: d.subject, knowledge: d.knowledge, mastered: d.mastered, before, limit });
  },
  next() {
    const list = this.data.list;
    this.fetch(list[list.length - 1].id, PAGE).then((r) => this.setData({ list: list.concat(r.list.map(view)), more: r.list.length === PAGE })).catch(F.toast);
  },
  /** 换筛选：旧列表先变淡留着，新的回来再换，不闪白 */
  filter(patch) { this.keep = false; this.setData(Object.assign({ loading: true }, patch)); this.load(); },
  tab(e) { const m = !!e.currentTarget.dataset.m; if (m !== this.data.mastered) this.filter({ mastered: m, subject: '', knowledge: '', list: [] }); },
  pickWeak(e) { const k = e.currentTarget.dataset.k; this.filter({ knowledge: this.data.knowledge === k ? '' : k }); },
  pickSubject(e) { this.filter({ subject: e.currentTarget.dataset.s, knowledge: '' }); },
  openItem(e) {
    steps.start(this.data.list.map((x) => x.itemId), 'mistakes');
    wx.navigateTo({ url: '/pages/item/item?id=' + e.currentTarget.dataset.id });
  },
  /** 就地划掉或放回去：先画上，存不成再退回来 */
  master(e) {
    const id = e.currentTarget.dataset.id, at = () => this.data.list.findIndex((x) => x.id === id);
    if (at() < 0) return;
    const next = !this.data.list[at()].done;
    const put = (done, by) => { const i = at(); if (i >= 0) this.setData({ ['list[' + i + '].done']: done, open: this.data.open - by, done: this.data.done + by }); }; // 列表已经换过就不用退，新数据本来就对
    put(next, next ? 1 : -1);
    if (next && wx.vibrateShort) wx.vibrateShort({ type: 'light' });
    api.master(id, next).catch((err) => { put(!next, next ? -1 : 1); F.toast(err); });
  },
  /** 题目重新排成 A4，不带孩子写过的答案；答案单独一页。打开后右上角可以打印或转发 */
  print() {
    if (this.data.printing || !this.data.child) return;
    this.setData({ printing: true });
    api.exportSheet(this.data.child.id, this.data.subject).then((r) => F.download(api.fileUrl(r.url))).then((filePath) => wx.openDocument({ filePath, fileType: 'pdf', showMenu: true, fail: () => F.toast(null, '这台手机打不开 PDF') }))
      .catch(F.toast).then(() => this.setData({ printing: false }));
  },
  shoot() { app.shoot('camera'); }
});

function view(r) {
  const b = r.stripBox, essay = r.kind === 'essay';
  return { id: r.id, itemId: r.itemId, done: !!r.mastered, name: essay ? r.student + ' → ' + r.answer : r.knowledge || r.subject, sub: [essay ? r.knowledge : r.errorType, F.when(r.createdAt)].filter(Boolean).join(' · '),
    strip: api.fileUrl(r.strip), ratio: r.stripRatio, mark: [{ id: r.itemId, verdict: 'wrong', x0: b[0], y0: b[1], x1: b[2], y1: b[3] }] };
}
