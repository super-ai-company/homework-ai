const api = require('../../utils/api');
const F = require('../../utils/format');
const app = getApp();

Page({
  data: { child: null, list: [], weak: [], subjects: [], open: 0, printable: 0, done: 0, week: {}, printing: false, mastered: false, subject: '', knowledge: '', loading: true, more: false, error: '' },
  onShow() { this.load(); },
  onPullDownRefresh() { this.load().then(() => wx.stopPullDownRefresh()); },

  load() {
    return app.refresh().then(() => {
      const c = app.child();
      if (!c) { this.setData({ child: null, list: [], weak: [], subjects: [], open: 0, printable: 0, loading: false }); return null; }
      if (this.data.child && this.data.child.id !== c.id) this.setData({ list: [], subject: '', knowledge: '' });
      this.setData({ child: c });
      return this.fetch(0).then((r) => this.setData({ list: r.list.map(view), weak: r.weak.map((w) => Object.assign({ key: w.subject + w.knowledge }, w)), subjects: r.subjects, open: r.open, printable: r.printable, done: r.mastered, week: r.week, more: r.list.length === 20, loading: false, error: '' }));
    }).catch((e) => this.setData({ loading: false, error: e.message, list: [] }));
  },
  fetch(before) {
    const d = this.data;
    return api.mistakes({ childId: d.child.id, subject: d.subject, knowledge: d.knowledge, mastered: d.mastered, before });
  },
  next() {
    const list = this.data.list;
    this.fetch(list[list.length - 1].id).then((r) => this.setData({ list: list.concat(r.list.map(view)), more: r.list.length === 20 })).catch(F.toast);
  },
  filter(patch) { this.setData(Object.assign({ list: [], loading: true }, patch)); this.load(); },
  tab(e) { this.filter({ mastered: !!e.currentTarget.dataset.m, subject: '', knowledge: '' }); },
  pickWeak(e) { const k = e.currentTarget.dataset.k; this.filter({ knowledge: this.data.knowledge === k ? '' : k }); },
  pickSubject(e) { this.filter({ subject: e.currentTarget.dataset.s, knowledge: '' }); },
  openItem(e) { wx.navigateTo({ url: '/pages/item/item?id=' + e.currentTarget.dataset.id }); },
  master(e) {
    const id = e.currentTarget.dataset.id, next = !this.data.mastered;
    api.master(id, next).then(() => { wx.showToast({ title: next ? '划掉一道' : '放回去了', icon: 'none' }); this.load(); }).catch(F.toast);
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

function view(r) { return { id: r.id, itemId: r.itemId, subject: r.subject, knowledge: r.knowledge, kind: r.kind, student: r.student, answer: r.answer, errorType: r.errorType, when: F.when(r.createdAt), strip: api.fileUrl(r.strip), ratio: r.stripRatio, mark: [{ id: r.itemId, verdict: 'wrong', x0: r.stripBox[0], y0: r.stripBox[1], x1: r.stripBox[2], y1: r.stripBox[3] }] }; }
