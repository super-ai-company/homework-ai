const api = require('../../utils/api');
const F = require('../../utils/format');
const app = getApp();

Page({
  data: { kids: [], used: 0, daily: 0, ready: false, error: '', version: require('../../utils/config').version },
  onShow() { this.load(); },
  load() {
    this.setData({ error: '' });
    app.refresh().then((me) => this.setData({ kids: me.children.map((c) => Object.assign({ gradeName: F.gradeName(c.grade) }, c)), used: me.usedPages, daily: me.dailyPages, ready: true }))
      .catch((e) => this.setData({ error: e.message }));
  },
  edit(e) { const id = e.currentTarget.dataset.id; wx.navigateTo({ url: '/pages/child/child' + (id ? '?id=' + id : '') }); },
  go(e) { wx.navigateTo({ url: e.currentTarget.dataset.u }); },
  quit() {
    F.confirm('注销并清空？', '所有孩子、作业照片、批改记录和错题本都会立即删除，不能恢复。', '全部删除').then((ok) => {
      if (!ok) return;
      api.deleteMe().then(() => { app.globalData.me = null; app.setChild(0); wx.showToast({ title: '已清空', icon: 'none' }); wx.switchTab({ url: '/pages/home/home' }); }).catch(F.toast);
    });
  }
});
