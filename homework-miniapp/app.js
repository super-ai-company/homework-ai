const api = require('./utils/api');

App({
  globalData: { me: null, childId: 0, shots: [] },

  onLaunch() {
    this.globalData.childId = wx.getStorageSync('hw_child') || 0;
    const m = wx.getUpdateManager && wx.getUpdateManager();
    if (m) m.onUpdateReady(() => m.applyUpdate());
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
