const api = require('../../utils/api');
const F = require('../../utils/format');
const app = getApp();

Page({
  data: { shots: [], busy: false, step: 0, percent: 0 },
  onLoad() { this.setData({ shots: app.globalData.shots.slice(0, 6) }); },

  preview(e) { wx.previewImage({ urls: this.data.shots, current: this.data.shots[e.currentTarget.dataset.i] }); },
  remove(e) {
    if (this.data.busy) return;
    this.changed();
    this.setData({ shots: this.data.shots.filter((_, i) => i !== e.currentTarget.dataset.i) });
  },
  edit(e) {
    if (this.data.busy) return;
    const i = e.currentTarget.dataset.i;
    wx.editImage({ src: this.data.shots[i], success: (r) => { this.changed(); this.setData({ ['shots[' + i + ']']: r.tempFilePath }); } });
  },
  add() {
    if (this.data.busy) return;
    wx.chooseMedia({
      count: 6 - this.data.shots.length, mediaType: ['image'], sourceType: ['camera', 'album'], sizeType: ['compressed'],
      success: (r) => { this.changed(); this.setData({ shots: this.data.shots.concat(r.tempFiles.map((f) => f.tempFilePath)).slice(0, 6) }); }
    });
  },
  /** 照片动过就重新建一次作业，避免旧页混进来 */
  changed() { this.draft = null; },

  go() {
    const shots = this.data.shots;
    if (this.data.busy || !shots.length) return;
    this.setData({ busy: true, step: 1, percent: 4 });
    const begin = this.draft ? Promise.resolve(this.draft) : api.createHomework(app.globalData.childId).then((h) => (this.draft = { id: h.id, done: 0 }));
    begin.then((d) => shots.reduce((p, path, i) => p.then(() => {
      if (i < d.done) return null; // 上次断网已传好的不重传
      this.setData({ step: i + 1 });
      return api.uploadPage(d.id, i + 1, path).then(() => { d.done = i + 1; this.setData({ percent: Math.round((i + 1) / shots.length * 100) }); });
    }), Promise.resolve()).then(() => api.submit(d.id)).then(() => wx.redirectTo({ url: '/pages/result/result?id=' + d.id })))
      .catch((e) => { this.setData({ busy: false }); F.toast(e); });
  }
});
