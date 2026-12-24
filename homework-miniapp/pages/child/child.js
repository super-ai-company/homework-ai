const api = require('../../utils/api');
const F = require('../../utils/format');
const app = getApp();

Page({
  data: { id: 0, name: '', grade: 0, grades: F.GRADES, agreed: false, ok: false, saving: false, then: '' },
  onLoad(q) {
    const me = app.globalData.me, c = q.id && me && me.children.find((x) => x.id === +q.id);
    if (c) this.setData({ id: c.id, name: c.name, grade: c.grade, agreed: true });
    else if (me && me.children.length) this.setData({ agreed: true }); // 已经同意过
    this.setData({ then: q.then || '' });
    wx.setNavigationBarTitle({ title: c ? '孩子信息' : '添加孩子' });
    this.check();
  },
  check() { const d = this.data; this.setData({ ok: !!d.name.trim() && d.grade > 0 && d.agreed }); },
  typing(e) { this.setData({ name: e.detail.value }); this.check(); },
  pick(e) { this.setData({ grade: e.currentTarget.dataset.g }); this.check(); },
  toggle() { this.setData({ agreed: !this.data.agreed }); this.check(); },
  legal(e) { wx.navigateTo({ url: '/pages/legal/legal?t=' + e.currentTarget.dataset.t }); },
  save() {
    const d = this.data;
    if (d.saving) return;
    if (!d.ok) { F.toast({ message: !d.name.trim() ? '先填一个称呼' : !d.grade ? '再选一下年级' : '请先勾选同意' }); return; }
    this.setData({ saving: true });
    api.saveChild(d.id, { name: d.name.trim(), grade: d.grade }).then((c) => {
      if (!d.id) app.setChild(c.id);
      return app.refresh();
    }).then(() => wx.navigateBack({ success: () => { if (d.then) setTimeout(() => app.shoot(d.then), 350); } }))
      .catch((e) => { this.setData({ saving: false }); F.toast(e); });
  },
  del() {
    F.confirm('删除「' + this.data.name + '」？', '他的作业照片、批改记录和错题本会一起删除，不能恢复。', '删除').then((ok) => {
      if (ok) api.deleteChild(this.data.id).then(() => app.refresh()).then(() => wx.navigateBack()).catch(F.toast);
    });
  }
});
