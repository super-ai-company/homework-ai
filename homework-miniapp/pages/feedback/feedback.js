const api = require('../../utils/api');
const F = require('../../utils/format');
Page({
  data: { ok: false, sending: false },
  typing(e) { this.text = e.detail.value.trim(); this.setData({ ok: this.text.length >= 2 }); },
  send() {
    if (!this.data.ok || this.data.sending) return;
    this.setData({ sending: true });
    api.feedback(this.text).then(() => { wx.showToast({ title: '收到了，谢谢', icon: 'none' }); setTimeout(() => wx.navigateBack(), 900); }).catch((e) => { this.setData({ sending: false }); F.toast(e); });
  }
});
