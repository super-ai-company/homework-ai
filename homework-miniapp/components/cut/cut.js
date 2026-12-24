/** 原题截图：照片的一小条，加上红笔。服务端截好的图直接用；示例作业在整页图上按 crop 取一块。 */
Component({
  properties: {
    src: { type: String, value: '' },
    ratio: { type: Number, value: 0.3 },
    width: { type: Number, value: 750 },
    mark: { type: Array, value: [] },
    crop: { type: Array, value: [] }, // 整页图上的千分比范围，空 = src 已经截好
    animate: { type: Boolean, value: false },
    done: { type: Boolean, value: false } // 弄懂了：整条划掉
  },
  data: { img: 'width:100%;height:100%', state: 'loading' },
  observers: {
    crop(c) {
      if (!c || c.length !== 4) return;
      const w = c[2] - c[0], h = c[3] - c[1], pct = (v) => (v * 100).toFixed(2) + '%';
      this.setData({ img: 'width:' + pct(1000 / w) + ';height:' + pct(1000 / h) + ';left:' + pct(-c[0] / w) + ';top:' + pct(-c[1] / h) });
    },
    src(s) { if (s !== this.last) { this.last = s; this.setData({ state: s ? 'loading' : 'bad' }); } }
  },
  methods: {
    ok() { this.setData({ state: 'ok' }); this.triggerEvent('load'); },
    bad() { this.setData({ state: 'bad' }); },
    pick(e) { this.triggerEvent('pick', e.detail); }
  }
});
