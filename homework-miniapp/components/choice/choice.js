/** 底部操作面板：系统菜单最多 6 项、不能写说明也不能标出当前项，所以自己画一个。 */
Component({
  properties: {
    show: { type: Boolean, value: false },
    title: { type: String, value: '' },
    note: { type: String, value: '' },
    items: { type: Array, value: [] } // { key, text, sub, on, tone: 'red' }
  },
  methods: {
    pick(e) { this.triggerEvent('pick', { key: e.currentTarget.dataset.k }); },
    close() { this.triggerEvent('close'); },
    stop() {}
  }
});
