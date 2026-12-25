/** 改批改：这一处到底是对、是错，还是没写。对、没写、去掉点一下就生效；错可以顺手改孩子写的和正确答案。 */
const F = require('../../utils/format');
const ALL = [{ key: 'correct', text: '对' }, { key: 'wrong', text: '错' }, { key: 'blank', text: '没写' }];
const ESSAY = [{ key: 'skip', text: '没有错' }, { key: 'wrong', text: '有错' }]; // 作文只圈错处，没错就不留记号

Component({
  properties: {
    show: { type: Boolean, value: false },
    item: { type: Object, value: null }, // 没有 id 就是补一处
    pic: { type: Object, value: null }, // { src, crop, ratio, box } 这一处的截图
    saving: { type: Boolean, value: false }
  },
  data: { v: '', student: '', answer: '', mark: [], opts: ALL, essay: false, fresh: false },
  observers: {
    'show, item, pic': function (show, it, pic) {
      if (!show || !it || !pic) { this.on = false; return; }
      if (this.on) return; // 打开着的时候，不冲掉正在填的字
      this.on = true;
      const essay = it.kind === 'essay', v = it.verdict === 'wrong' || (essay && !it.id) ? 'wrong' : it.verdict;
      this.was = { student: F.math(it.student), answer: it.verdict === 'correct' ? '' : F.math(it.answer) }; // 判对的答案是照抄孩子写的，不拿来预填
      this.setData({ v, essay, fresh: false, opts: essay ? ESSAY : ALL, student: this.was.student, answer: this.was.answer });
      this.draw(v);
    }
  },
  methods: {
    /** 选了什么，截图上就先画出来 */
    draw(v) { const b = this.data.pic.box; this.setData({ mark: [{ id: 'fix', verdict: v || 'checking', x0: b[0], y0: b[1], x1: b[2], y1: b[3] }] }); },
    pick(e) {
      const k = e.currentTarget.dataset.k, it = this.data.item;
      if (k === 'wrong') { this.setData({ v: k, fresh: true }); this.draw(k); return; }
      if (it.id && k === it.verdict) { this.close(); return; }
      this.send({ verdict: k });
    },
    typing(e) { this.setData({ [e.currentTarget.dataset.f]: e.detail.value }); },
    save() {
      const d = { verdict: 'wrong' }, now = this.data, it = now.item;
      ['student', 'answer'].forEach((k) => { if (now[k].trim() !== this.was[k]) d[k] = now[k].trim(); });
      if (it.id && it.verdict === 'wrong' && d.student === undefined && d.answer === undefined) { this.close(); return; }
      if (now.answer.trim() && now.answer.trim() === now.student.trim()) { wx.showToast({ title: now.essay ? '两处写得一样，那就是没有错' : '写的和正确答案一样，那就选「对」', icon: 'none', duration: 2600 }); return; }
      this.send(d);
    },
    skip() { this.send({ verdict: 'skip' }); },
    send(d) { if (!this.data.saving) this.triggerEvent('save', d); },
    close() { this.triggerEvent('close'); },
    stop() {}
  }
});
