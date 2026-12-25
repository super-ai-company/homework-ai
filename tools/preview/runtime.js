// 在浏览器里跑小程序页面的最小运行时：只支持本项目用到的 WXML/API，用于开发时看界面和自动走流程。不等同真机。
(() => {
  const REAL = () => window.__TRY && !window.__PICK; // 真人试用；自动走查时设了 __PICK
  const W = innerWidth, files = window.__FILES, API = window.__API;
  const px = (css) => css.replace(/(-?[\d.]+)rpx/g, (_, n) => (n * W / 750).toFixed(3) + 'px');
  // ---- 模块 ----
  const mods = {};
  const resolve = (from, p) => { const a = p.startsWith('/') ? [] : from.split('/').slice(0, -1); p.split('/').forEach((x) => { if (x === '..') a.pop(); else if (x && x !== '.') a.push(x); }); const r = a.join('/'); return files[r + '.js'] ? r + '.js' : r; };
  function load(file, extra = {}) {
    if (mods[file]) return mods[file].exports;
    const m = mods[file] = { exports: {} };
    new Function('require', 'module', 'exports', 'wx', 'getApp', 'App', 'Page', 'Component', files[file] + '\n//# sourceURL=' + file)((p) => load(resolve(file, p)), m, m.exports, wx, () => app, extra.App, extra.Page, extra.Component);
    return m.exports;
  }
  function define(file, kind) { let def; delete mods[file]; load(file, { [kind]: (d) => { def = d; } }); return def; }
  // ---- WXML ----
  const cache = {};
  function parse(src) {
    const root = { c: [] }, st = [root]; let i = 0;
    src = src.replace(/<!--[\s\S]*?-->/g, '');
    while (i < src.length) {
      if (src[i] !== '<') { let j = src.indexOf('<', i); if (j < 0) j = src.length; const t = src.slice(i, j); if (t.trim()) st.at(-1).c.push({ t: t.replace(/\s*\n\s*/g, '') }); i = j; continue; }
      let j = i + 1, q = '', b = 0;
      for (; j < src.length; j++) { const ch = src[j]; if (q) { if (ch === q) q = ''; } else if (ch === '"' || ch === "'") q = ch; else if (ch === '>') break; }
      const raw = src.slice(i + 1, j); i = j + 1;
      if (raw[0] === '/') { st.pop(); continue; }
      const self = raw.endsWith('/'), name = /^[\w-]+/.exec(raw)[0], a = {};
      raw.slice(name.length, self ? -1 : undefined).replace(/([\w:.-]+)(?:\s*=\s*"([^"]*)")?/g, (_, k, v) => { a[k] = v === undefined ? '{{true}}' : v; });
      const n = { n: name, a, c: [] }; st.at(-1).c.push(n); if (!self) st.push(n);
    }
    return root.c;
  }
  const fns = {};
  const ev = (e, s) => { try { return (fns[e] ||= new Function('$s', 'with($s){return (' + e + ')}'))(s); } catch (x) { return undefined; } };
  const val = (v, s) => { const m = /^\{\{([\s\S]*)\}\}$/.exec(v); if (m && !m[1].includes('}}')) return ev(m[1], s); return v.replace(/\{\{([\s\S]*?)\}\}/g, (_, e) => { const r = ev(e, s); return r === undefined || r === null ? '' : r; }); };
  const TAGS = { view: 'div', text: 'span', image: 'div', input: 'input', textarea: 'textarea', 'scroll-view': 'div', 'movable-area': 'div', 'movable-view': 'div' };
  function vnodes(nodes, s, inst, key = '') {
    const out = []; let chain = null;
    nodes.forEach((n, i) => {
      if (n.t !== undefined) { out.push({ text: String(val(n.t, s)) }); return; }
      const a = n.a;
      if (a['wx:for'] !== undefined) {
        const arr = val(a['wx:for'], s) || [], it = a['wx:for-item'] || 'item', ix = a['wx:for-index'] || 'index';
        arr.forEach((v, k) => { const s2 = scope({ ...s.__raw, [it]: v, [ix]: k }); if (a['wx:if'] !== undefined && !val(a['wx:if'], s2)) return; const wk = a['wx:key']; out.push(...one(n, s2, inst, key + i + ':' + (wk && wk !== '*this' ? v[wk] : k))); });
        return;
      }
      if (a['wx:if'] !== undefined) { chain = !!val(a['wx:if'], s); if (!chain) return; }
      else if (a['wx:elif'] !== undefined) { if (chain) return; chain = !!val(a['wx:elif'], s); if (!chain) return; }
      else if (a['wx:else'] !== undefined) { if (chain) return; }
      out.push(...one(n, s, inst, key + i));
    });
    return out;
  }
  const scope = (raw) => { return new Proxy(raw, { has: (t, k) => typeof k === 'string', get: (t, k) => (k === '__raw' ? raw : k === Symbol.unscopables ? undefined : t[k]) }); };
  function one(n, s, inst, key) {
    if (n.n === 'block') return vnodes(n.c, s, inst, key + '/');
    const at = {}, on = {};
    for (const k in n.a) { if (k.startsWith('wx:')) continue; const m = /^(bind|catch):?(\w+)$/.exec(k); if (m) on[m[2]] = [n.a[k], m[1] === 'catch']; else at[k] = val(n.a[k], s); }
    return [{ n: n.n, at, on, key: key + n.n, inst, c: vnodes(n.c, s, inst, key + '/') }];
  }
  const camel = (k) => k.replace(/-(\w)/g, (_, c) => c.toUpperCase());
  function patch(parent, list) {
    const old = [...parent.childNodes].filter((x) => !x.__skip), byKey = new Map(old.filter((o) => o.__key).map((o) => [o.__key, o])); let idx = 0;
    const keep = new Set();
    list.forEach((v) => {
      let el;
      if (v.text !== undefined) { el = old.find((o) => o.nodeType === 3 && !keep.has(o)) || document.createTextNode(''); if (el.data !== v.text) el.data = v.text; }
      else { el = byKey.get(v.key); if (!el || keep.has(el)) el = create(v); update(el, v); }
      keep.add(el); const at = [...parent.childNodes].filter((x) => !x.__skip)[idx]; if (at !== el) parent.insertBefore(el, at || null); idx++;
    });
    old.forEach((o) => { if (!keep.has(o)) { o.__comp && o.__comp.off?.(); o.remove(); } });
  }
  function create(v) {
    const comp = v.inst.using[v.n], el = document.createElement(comp ? 'wx-' + v.n : TAGS[v.n] || 'div');
    el.__key = v.key; el.classList.add('wx-' + v.n);
    if (comp) mount(el, comp, v);
    if (v.n === 'image') { const im = document.createElement('img'); im.__skip = true; el.append(im); im.onload = () => { if (el.__v.at.mode === 'widthFix') { im.style.height = 'auto'; el.style.height = im.getBoundingClientRect().height + 'px'; } fire(el, 'load', { width: im.naturalWidth, height: im.naturalHeight }); }; im.onerror = () => fire(el, 'error', {}); }
    el.addEventListener('click', (e) => { const h = el.__v.on.tap; if (!h || e.__stop) return; if (h[1]) e.__stop = true; fire(el, 'tap', { x: e.pageX, y: e.pageY }, [{ clientX: e.clientX, clientY: e.clientY }]); });
    el.addEventListener('input', () => fire(el, 'input', { value: el.value }));
    return el;
  }
  function fire(el, name, detail, changedTouches) { const h = el.__v.on[name]; if (!h) return; const ds = {}; for (const k in el.__v.at) if (k.startsWith('data-')) ds[camel(k.slice(5))] = el.__v.at[k]; el.__v.inst.call(h[0], { type: name, detail, changedTouches, currentTarget: { dataset: ds }, target: { dataset: ds } }); }
  function update(el, v) {
    const p = el.__v; el.__v = v; const a = v.at;
    if (el.__comp) { el.__comp.props(a); return; }
    const cls = 'wx-' + v.n + ' ' + (a.class || ''); if (el.className !== cls) el.className = cls;
    const st = px(String(a.style || '')); if (!p || el.__st !== st) { const h = el.style.height; el.setAttribute('style', st); el.__st = st; if (a.mode === 'widthFix' && h && !/height/.test(st)) el.style.height = h; }
    if (a['aria-label']) el.setAttribute('aria-label', a['aria-label']); if (a['aria-role']) el.setAttribute('role', a['aria-role']); if (a.id) el.id = a.id;
    if (v.n === 'image') { const im = el.firstChild; im.style.cssText = 'display:block;width:100%;height:' + (a.mode === 'widthFix' ? 'auto' : '100%') + ';object-fit:' + ({ aspectFill: 'cover', aspectFit: 'contain' }[a.mode] || 'fill'); const s = String(a.src || ''); const u = s.startsWith('/images') ? (window.__TRY ? './mini' : '/mini') + s : s.replace(API, ''); if (im.getAttribute('src') !== u) im.setAttribute('src', u); return; }
    if (v.n === 'input' || v.n === 'textarea') { if (a.placeholder) el.placeholder = a.placeholder; if (a.maxlength) el.maxLength = a.maxlength; if (a.value !== undefined && el.value !== a.value) el.value = a.value; return; }
    patch(el, v.c);
  }
  function instance(def, base, root) {
    const json = JSON.parse(files[base + '.json'] || '{}'), using = {}; for (const k in json.usingComponents || {}) using[k] = json.usingComponents[k].replace(/^\//, '');
    const tree = cache[base] ||= parse(files[base + '.wxml']); let queued = false;
    const inst = Object.assign({}, def, def.methods || {}, { using, json, data: JSON.parse(JSON.stringify(def.data || {})),
      setData(patchObj, cb) { for (const k in patchObj) { const path = k.replace(/\[(\d+)\]/g, '.$1').split('.'); let o = inst.data; path.slice(0, -1).forEach((x) => { o = o[x]; }); o[path.at(-1)] = patchObj[k]; } if (!queued) { queued = true; Promise.resolve().then(() => { queued = false; inst.render(); cb && cb(); }); } },
      createSelectorQuery() { let el, cb; const q = { select(s) { el = root.querySelector(s); return q; }, boundingClientRect(f) { cb = f; return q; }, exec() { setTimeout(() => cb(el && el.getBoundingClientRect())); } }; return q; },
      call(n, e) { inst[n](e); }, render() { patch(root, vnodes(tree, scope({ ...inst.data }), inst)); } });
    return inst;
  }
  function mount(el, base, v) {
    const def = define(base + '.js', 'Component'), sh = el.attachShadow({ mode: 'open' }), css = document.createElement('style'), box = document.createElement('div');
    css.textContent = BASE + px(files[base + '.wxss'] || ''); box.style.display = 'contents'; sh.append(css, box);
    const d = { ...(def.data || {}) }; for (const k in def.properties) d[k] = def.properties[k].value;
    const inst = instance({ ...def, data: d }, base, box); inst.triggerEvent = (n, detail) => fire(el, n, detail); let last = {};
    el.__comp = { props(a) { const ch = {}; for (const k in def.properties) if (a[k] !== undefined) { const x = def.properties[k].type === Number ? Number(a[k]) : a[k]; const sig = JSON.stringify(x); if (last[k] !== sig) { last[k] = sig; ch[k] = x; } }
      if (!Object.keys(ch).length && el.__ready) return; el.__ready = true; Object.assign(inst.data, ch); for (const ks in def.observers || {}) { const keys = ks.split(',').map((x) => x.trim()); def.observers[ks].apply(inst, keys.map((k) => inst.data[k])); } inst.setData({}); } };
  }
  const BASE = '*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}.wx-image{overflow:hidden}.wx-image>img{pointer-events:none}.wx-text{white-space:pre-wrap}input,textarea{border:0;outline:0;font:inherit;color:inherit;resize:none;width:100%}.wx-scroll-view{overflow:auto}.wx-movable-area{overflow:auto;position:relative}.wx-movable-view{position:absolute;left:0;top:0}';
  // ---- 页面栈 ----
  const stack = [], appJson = JSON.parse(files['app.json']), tabs = appJson.tabBar.list.map((t) => t.pagePath);
  const host = document.getElementById('app');
  const parseUrl = (u) => { const [p, q] = u.replace(/^\//, '').split('?'); return [p, Object.fromEntries(new URLSearchParams(q || ''))]; };
  function show(p) { [...host.children].forEach((c) => { c.style.display = c === p.el ? '' : 'none'; }); document.querySelectorAll('style[data-page]').forEach((s) => { s.disabled = s !== p.css; }); chrome(p); scrollTo(0, p.y || 0); p.inst.onShow?.(); window.__page = p.inst; }
  function chrome(p) {
    const custom = p.inst.json.navigationStyle === 'custom', nav = document.getElementById('nav'); nav.style.display = custom ? 'none' : ''; nav.style.background = p.inst.json.navigationBarBackgroundColor || '#F3F6F4';
    nav.querySelector('b').textContent = p.title ?? p.inst.json.navigationBarTitleText; nav.querySelector('i').textContent = stack.length > 1 ? '‹' : '';
    host.style.paddingTop = custom ? 0 : window.__TRY ? '48px' : '88px'; const t = document.getElementById('tab'), isTab = tabs.includes(p.route); t.style.display = isTab ? '' : 'none'; host.style.paddingBottom = isTab ? '84px' : 0;
    t.innerHTML = appJson.tabBar.list.map((x) => `<div data-p="${x.pagePath}" style="color:${x.pagePath === p.route ? appJson.tabBar.selectedColor : appJson.tabBar.color}"><img src="${window.__TRY ? "./" : "/"}mini/${x.pagePath === p.route ? x.selectedIconPath : x.iconPath}">${x.text}</div>`).join('');
    [...t.children].forEach((c) => { c.onclick = () => wx.switchTab({ url: '/' + c.dataset.p }); });
  }
  function openRaw(route, q) {
    const el = document.createElement('div'), css = document.createElement('style'); css.dataset.page = route;
    css.textContent = px(files[route + '.wxss'] || '').replace(/(^|[}\s])page(\s*\{)/g, '$1body$2'); document.head.append(css); host.append(el);
    const prev = stack.at(-1); if (prev) { prev.y = scrollY; prev.inst.onHide?.(); }
    const inst = instance(define(route + '.js', 'Page'), route, el), p = { route, el, css, inst }; stack.push(p); inst.onLoad?.(q); inst.render(); show(p); return p;
  }
  function close() { const p = stack.pop(); p.inst.onUnload?.(); p.el.remove(); p.css.remove(); }
  const sheet = (html) => { const d = document.createElement('div'); d.className = 'mask'; d.innerHTML = html; document.body.append(d); return d; };
  window.wx = {
    getAccountInfoSync: () => ({ miniProgram: { envVersion: 'develop' } }), getWindowInfo: () => ({ statusBarHeight: 44, windowWidth: W }), getMenuButtonBoundingClientRect: () => ({ top: window.__TRY ? 14 : 48, height: 32 }),
    getUpdateManager: () => ({ onUpdateReady(f) { window.__newVersion = f; }, applyUpdate() { window.__restarted = true; } }), // 走查时调 __newVersion() 当作新版下载好了
    downloadFile(o) { if (REAL()) { o.success({ statusCode: 200, tempFilePath: o.url }); return; } fetch(o.url.replace(API, '')).then((r) => { window.__DL = [r.status, r.headers.get('content-type')]; o.success({ statusCode: r.status, tempFilePath: o.url }); }); }, showShareImageMenu(o) { window.__SHARE = o.path; if (REAL()) wx.previewImage({ urls: [o.path] }); }, openDocument(o) { window.__DOC = o.filePath; if (REAL()) location.href = o.filePath.replace(API, ''); },
    getStorageSync: (k) => { const v = localStorage.getItem(k); return v === null ? '' : JSON.parse(v); }, setStorageSync: (k, v) => localStorage.setItem(k, JSON.stringify(v)), removeStorageSync: (k) => localStorage.removeItem(k),
    pageScrollTo(o) { const p = stack.at(-1), t = o.selector && p.el.querySelector(o.selector); const y = o.selector ? (t ? t.getBoundingClientRect().top + scrollY - parseFloat(host.style.paddingTop || 0) + (o.offsetTop || 0) : scrollY) : o.scrollTop; scrollTo({ top: Math.max(0, y), behavior: o.duration ? 'smooth' : 'auto' }); },
    hideTabBar() { document.getElementById('tab').style.display = 'none'; }, showTabBar() { if (tabs.includes(stack.at(-1).route)) document.getElementById('tab').style.display = ''; },
    login: (o) => setTimeout(() => o.success({ code: 'x' })), vibrateShort() {}, stopPullDownRefresh() {}, setNavigationBarTitle(o) { const p = stack.at(-1); if (p) { p.title = o.title; document.querySelector('#nav b').textContent = o.title; } },
    request(o) { let u = o.url.replace(API, ''); const m = o.method || 'GET'; if (m === 'GET' && o.data) { const d = Object.entries(o.data).filter(([, v]) => v !== undefined); u += '?' + new URLSearchParams(d); } fetch(u, { method: m, headers: o.header, body: m === 'GET' ? undefined : JSON.stringify(o.data || {}) }).then(async (r) => o.success({ statusCode: r.status, data: await r.json().catch(() => '') }), (e) => o.fail({ errMsg: String(e) })); },
    uploadFile(o) { fetch(o.filePath).then((r) => r.blob()).then((b) => { const f = new FormData(); for (const k in o.formData) f.append(k, o.formData[k]); f.append(o.name, b, 'a.jpg'); return fetch(o.url.replace(API, ''), { method: 'POST', headers: o.header, body: f }); }).then(async (r) => o.success({ statusCode: r.status, data: await r.text() }), (e) => o.fail({ errMsg: String(e) })); },
    chooseMedia(o) { if (REAL()) { const f = document.createElement('input'); f.type = 'file'; f.accept = 'image/*'; if (o.sourceType.length === 1 && o.sourceType[0] === 'camera') f.capture = 'environment'; else f.multiple = o.count > 1; f.onchange = () => { const l = [...f.files].slice(0, o.count); if (l.length) o.success({ tempFiles: l.map((x) => ({ tempFilePath: URL.createObjectURL(x) })) }); }; f.click(); return; } o.success({ tempFiles: (window.__PICK || ['/fixtures/math.jpg']).slice(0, o.count).map((x) => ({ tempFilePath: x })) }); }, editImage(o) { if (window.__TRY) { wx.showToast({ title: '试用网页不支持裁剪，微信里可以' }); return; } o.success({ tempFilePath: o.src }); }, previewImage(o) { const d = sheet('<img style="max-width:100%;max-height:100%">'); d.querySelector('img').src = String(o.current || o.urls[0]).replace(API, ''); d.onclick = () => d.remove(); },
    navigateTo(o) { openRaw(...parseUrl(o.url)); }, redirectTo(o) { close(); openRaw(...parseUrl(o.url)); }, navigateBack(o = {}) { if (stack.length < 2) { o.fail?.(); return; } close(); show(stack.at(-1)); o.success?.(); }, switchTab(o) { while (stack.length) close(); openRaw(...parseUrl(o.url)); },
    showToast(o) { document.querySelector('.toast')?.remove(); const d = document.createElement('div'); d.className = 'toast'; d.textContent = o.title; document.body.append(d); setTimeout(() => d.remove(), o.duration || 1500); },
    showModal(o) { const d = sheet(`<div class="modal"><b>${o.title}</b><p>${o.content}</p><div><span data-c="0">取消</span><span data-c="1" style="color:${o.confirmColor}">${o.confirmText}</span></div></div>`); d.onclick = (e) => { const c = e.target.dataset.c; if (c === undefined) return; d.remove(); o.success({ confirm: c === '1' }); }; },
    showActionSheet(o) { const d = sheet(`<div class="as">${o.alertText ? `<small>${o.alertText}</small>` : ''}${o.itemList.map((t, i) => `<div data-i="${i}">${t}</div>`).join('')}<div data-i="-1">取消</div></div>`); d.onclick = (e) => { const i = e.target.dataset.i; if (i === undefined) return; d.remove(); if (+i >= 0) o.success({ tapIndex: +i }); }; }
  };
  const st = document.createElement('style'); st.textContent = BASE + px(files['app.wxss']).replace(/^page(\s*\{)/gm, 'body$1').replace(/view, text, input, textarea, image, scroll-view, button \{[^}]*\}/, ''); document.head.append(st);
  let app; { const def = define('app.js', 'App'); app = def; app.onLaunch?.(); }
  document.querySelector('#nav i').onclick = () => wx.navigateBack();
  openRaw(...parseUrl(new URLSearchParams(location.search).get('p') || '/pages/home/home'));
})();
