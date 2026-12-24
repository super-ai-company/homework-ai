const api = require('../../utils/api');
const F = require('../../utils/format');
const app = getApp();
// 示范作业上每个答案的位置（千分比），与 images/demo-sheet.jpg 对应
const DEMO = [['correct', 240, 125, 315, 225], ['correct', 212, 345, 286, 445], ['correct', 284, 565, 392, 660], ['correct', 212, 785, 278, 880], ['wrong', 666, 125, 742, 225], ['correct', 660, 345, 694, 445], ['correct', 666, 565, 768, 660], ['correct', 666, 785, 732, 880]]
  .map((d, i) => ({ id: i + 1, verdict: d[0], x0: d[1], y0: d[2], x1: d[3], y1: d[4] }));

Page({
  data: { navTop: 24, navH: 40, child: null, list: [], loading: true, error: '', more: false, left: 99, demo: [], note: false },

  onLoad() {
    const win = wx.getWindowInfo(), cap = wx.getMenuButtonBoundingClientRect();
    this.setData({ navTop: cap.top || win.statusBarHeight || 24, navH: cap.height || 32 });
    this.t1 = setTimeout(() => this.setData({ demo: DEMO }), 350);
    this.t2 = setTimeout(() => this.setData({ note: true }), 1750);
  },
  onShow() { this.load(); },
  onHide() { clearTimeout(this.poll); },
  onUnload() { clearTimeout(this.poll); clearTimeout(this.t1); clearTimeout(this.t2); },
  onPullDownRefresh() { this.load().then(() => wx.stopPullDownRefresh()); },

  load() {
    clearTimeout(this.poll);
    return app.refresh().then((me) => {
      const c = app.child();
      this.setData({ child: c && Object.assign({ gradeName: F.gradeName(c.grade) }, c), left: Math.max(0, me.dailyPages - me.usedPages) });
      return c ? api.homeworks(c.id) : [];
    }).then((rows) => {
      this.setData({ list: rows.map(view), loading: false, error: '', more: rows.length === 20 });
      if (rows.some((r) => r.waiting > 0)) this.poll = setTimeout(() => this.load(), 4000);
    }).catch((e) => this.setData({ loading: false, error: this.data.list.length ? '' : e.message, child: this.data.child || app.child() }));
  },
  next() {
    const list = this.data.list;
    api.homeworks(app.globalData.childId, list[list.length - 1].id)
      .then((rows) => this.setData({ list: list.concat(rows.map(view)), more: rows.length === 20 })).catch(F.toast);
  },
  camera() { app.shoot('camera'); },
  album() { app.shoot('album'); },
  open(e) { wx.navigateTo({ url: '/pages/result/result?id=' + e.currentTarget.dataset.id }); },

  pickChild() {
    const me = app.globalData.me;
    if (!me || !me.children.length) { wx.navigateTo({ url: '/pages/child/child' }); return; }
    const names = me.children.map((c) => c.name + '（' + F.gradeName(c.grade) + '）');
    if (names.length < 5) names.push('添加孩子');
    wx.showActionSheet({
      itemList: names,
      success: (r) => {
        const c = me.children[r.tapIndex];
        if (!c) { wx.navigateTo({ url: '/pages/child/child' }); return; }
        app.setChild(c.id);
        this.setData({ list: [], loading: true });
        this.load();
      }
    });
  },
  onShareAppMessage() { return { title: '作业拍一张，红笔帮你批', path: '/pages/home/home', imageUrl: '/images/share.jpg' }; }
});

function view(r) {
  const c = r.counts, todo = c.wrong + c.blank + c.unsure;
  let state = 'perfect';
  if (r.waiting > 0) state = 'busy';
  else if (r.failed >= r.pages) state = 'failed';
  else if (todo) state = '';
  else if (r.essays > 0) state = 'essay'; // 有作文点评就提示去看，别被「全对」盖住
  return { id: r.id, title: r.title, subject: r.subject || '', bad: r.failed, pages: r.pages, when: F.when(r.createdAt), image: api.fileUrl(r.image), todo, state };
}
