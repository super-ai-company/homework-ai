const api = require('./utils/api');
const { confirm } = require('./utils/format');

App({
  globalData: { me: null, childId: 0, shots: [] },

  onLaunch() {
    this.globalData.childId = wx.getStorageSync('hw_child') || 0;
    const m = wx.getUpdateManager && wx.getUpdateManager();
    // 先问再重启：重启会丢掉还没开始批的照片。取消也不耽误，微信下次冷启动自己换成新版
    if (m) m.onUpdateReady(() => confirm('有新版本', '现在重启就能用上，还没开始批的照片要重新选。先取消也行，下次重新打开会自动更新。', '现在重启').then((ok) => { if (ok) m.applyUpdate(); }));
  },

  refresh() { return api.me().then((me) => this.take(me)); },
  /** 记下「我」，并保证 childId 指向一个还存在的孩子 */
  take(me) {
    this.globalData.me = me;
    if (!me.children.some((c) => c.id === this.globalData.childId)) this.setChild(me.children.length ? me.children[0].id : 0);
    return me;
  },
  setChild(id) {
    this.globalData.childId = id;
    wx.setStorageSync('hw_child', id);
  },
  child() {
    const me = this.globalData.me;
    return (me && me.children.find((c) => c.id === this.globalData.childId)) || null;
  },

  /** 选照片后进确认页。camera / album */
  shoot(source) {
    if (!this.child()) { wx.navigateTo({ url: '/pages/child/child?then=' + source }); return; }
    const app = this;
    wx.chooseMedia({
      count: source === 'camera' ? 1 : 6, mediaType: ['image'], sourceType: [source], sizeType: ['compressed'],
      success(r) {
        app.globalData.shots = r.tempFiles.map((f) => f.tempFilePath);
        wx.navigateTo({ url: '/pages/shoot/shoot' });
      }
    });
  }
});
