/** 把批改结果画在照片上。坐标是千分比；ratio = 图片高 / 宽；width = 照片显示宽度（rpx）。 */
const NAMES = { correct: '对', wrong: '错', blank: '没写', unsure: '请看一眼', checking: '核对中', skip: '去掉了' };
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));

Component({
  properties: {
    items: { type: Array, value: [] },
    ratio: { type: Number, value: 1.4 },
    width: { type: Number, value: 750 },
    animate: { type: Boolean, value: false }
  },
  data: { list: [] },
  observers: {
    'items, ratio, width': function (items, ratio, width) {
      const seen = this.seen || (this.seen = {});
      const H = width * ratio;
      let order = 0;
      const boxes = (items || []).map((it) => [it.x0 * width / 1000, it.y0 * H / 1000, it.x1 * width / 1000, it.y1 * H / 1000]);
      const hits = (self, l, t, s) => boxes.some((b, j) => j !== self && l + s * 0.15 < b[2] && l + s > b[0] && t < b[3] && t + s > b[1]);
      const again = this.again, rects = [];
      const list = (items || []).map((it, i) => {
        const x = it.x0 * width / 1000, y = it.y0 * H / 1000, w = (it.x1 - it.x0) * width / 1000, h = (it.y1 - it.y0) * H / 1000;
        let L, T, W, S;
        if (it.verdict === 'correct') { // 勾打在答案右下角，不盖住字
          W = S = clamp(h * 1.25, 30, 58);
          L = clamp(x + w - W * 0.2, 0, width - W); T = clamp(y + h * 0.55 - S * 0.62, 0, H - S);
          if (hits(i, L, T, W)) { W = S = clamp(h * 0.7, 20, 40); L = x + w - W * 0.8; T = y + h - S * 0.8; } // 表格、密排的题：勾缩小，留在自己格子里
        } else {
          const pad = it.verdict === 'blank' ? 2 : 9, side = it.verdict === 'blank' ? 2 : 10 + w * 0.05; // 题越长，圈越要让出两头
          W = Math.max(w + side * 2, 46); S = Math.max(h + pad * 2, 38);
          L = x + w / 2 - W / 2; T = y + h / 2 - S / 2;
        }
        rects.push([L, T, L + W, T + S]);
        const key = it.id + it.verdict, fresh = this.data.animate && !seen[key];
        seen[key] = 1;
        const done = !!it.done && it.verdict !== 'correct', redo = done && again && !seen[it.id + 'done']; // 刚弄懂的：勾要写给他看
        seen[it.id + 'done'] = done ? 1 : 0;
        const s = clamp(h * 1.1, 34, 56); // 和服务端 Pen.java 同一套摆放
        const pct = (v, all) => (v / all * 100).toFixed(2) + '%';
        return {
          id: it.id, kind: it.verdict, alt: i % 2, fresh, delay: fresh ? Math.min(order++ * 130, 2600) : 0,
          label: (it.no || '') + ' ' + NAMES[it.verdict] + (done ? '，已弄懂' : ''),
          done, redo, tick: done ? 'left:' + pct(clamp(L + W - s * 0.55, 0, width - s), width) + ';top:' + pct(clamp(T + S - s * 0.62, 0, H - s), H) + ';width:' + pct(s, width) + ';height:' + pct(s, H) : '',
          style: 'left:' + pct(L, width) + ';top:' + pct(T, H) + ';width:' + pct(W, width) + ';height:' + pct(S, H)
        };
      });
      rects.forEach((r, i) => {
        let gap = 88;
        rects.forEach((o, j) => { if (j !== i) gap = Math.min(gap, Math.max(o[0] - r[2], r[0] - o[2], o[1] - r[3], r[1] - o[3])); });
        const pad = (size) => Math.max(0, Math.min((88 - size) / 2, gap / 2)).toFixed(1), x = pad(r[2] - r[0]), y = pad(r[3] - r[1]);
        list[i].hit = 'left:-' + x + 'rpx;right:-' + x + 'rpx;top:-' + y + 'rpx;bottom:-' + y + 'rpx';
      });
      if (list.length) this.again = true;
      this.setData({ list });
    }
  },
  methods: {
    tap(e) { this.triggerEvent('pick', { id: e.currentTarget.dataset.id }); }
  }
});
