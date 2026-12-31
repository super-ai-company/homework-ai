#!/usr/bin/env node
/**
 * 小程序工程静态自检（不依赖微信开发者工具）：
 *  1. app.json 里每个 page 都有 .js/.json/.wxml/.wxss 四件套
 *  2. 所有 JSON 合法
 *  3. 所有 .js 语法检查（vm.Script）
 *  4. WXML 标签配平
 *  5. WXML 里 bindtap/catchtap/bind:xxx 等事件处理函数在对应 .js 中存在
 *  6. 引用的本地图片（wxml src / wxss url）存在
 *  7. usingComponents 指向的组件四件套存在
 * 用法：node scripts/check.js [--release]。--release 查的是要上传的正式包：AppID、域名还是占位的，或带着试用口令，直接不通过
 */
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const ROOT = path.resolve(__dirname, '..');
const errors = [];
const warns = [];
const RELEASE = process.argv.includes('--release');
const err = (m) => errors.push(m);
const rel = (p) => path.relative(ROOT, p);

function walk(dir, out) {
  out = out || [];
  for (const name of fs.readdirSync(dir)) {
    if (name === 'node_modules' || name === 'scripts' || name.startsWith('.')) continue;
    const p = path.join(dir, name);
    const st = fs.statSync(p);
    if (st.isDirectory()) walk(p, out); else out.push(p);
  }
  return out;
}

const files = walk(ROOT);
const exists = (p) => fs.existsSync(p);

/* 1. app.json + 页面四件套 */
let appJson = null;
try {
  appJson = JSON.parse(fs.readFileSync(path.join(ROOT, 'app.json'), 'utf8'));
} catch (e) {
  err('app.json 不是合法 JSON：' + e.message);
}
const triples = ['js', 'json', 'wxml', 'wxss'];
if (appJson) {
  if (!Array.isArray(appJson.pages) || !appJson.pages.length) err('app.json 缺少 pages');
  (appJson.pages || []).forEach((pg) => {
    triples.forEach((ext) => {
      if (!exists(path.join(ROOT, pg + '.' + ext))) err('页面缺文件：' + pg + '.' + ext);
    });
  });
  const dup = (appJson.pages || []).filter((p, i, a) => a.indexOf(p) !== i);
  if (dup.length) err('app.json pages 重复：' + dup.join(','));
  
}
['app.js', 'app.wxss', 'sitemap.json', 'project.config.json'].forEach((f) => {
  if (!exists(path.join(ROOT, f))) err('缺少 ' + f);
});

/* 2. JSON */
files.filter((f) => f.endsWith('.json')).forEach((f) => {
  try { JSON.parse(fs.readFileSync(f, 'utf8')); } catch (e) { err('JSON 不合法 ' + rel(f) + '：' + e.message); }
});

/* 3. JS 语法 */
files.filter((f) => f.endsWith('.js')).forEach((f) => {
  const src = fs.readFileSync(f, 'utf8');
  try {
    // 包成函数体，允许 return / await 外的 CommonJS 写法
    new vm.Script('(function(require,module,exports,wx,getApp,Page,App,Component,requirePlugin,getCurrentPages){' + src + '\n})', { filename: rel(f) });
  } catch (e) {
    err('JS 语法错误 ' + rel(f) + '：' + e.message);
  }
  if (/\?\.|\?\?/.test(src.replace(/\/\/.*$/gm, '').replace(/'[^'\n]*'|"[^"\n]*"/g, ''))) {
    warns.push('使用了 ?. 或 ??（旧版微信可能不支持）：' + rel(f));
  }
  if (/\(\?<[=!]/.test(src)) err('使用了正则后行断言（旧版 iOS 不支持）：' + rel(f));
});

/* 4/5/6. WXML */
function scanWxml(src, file) {
  const stack = [];
  const tags = [];
  let i = 0;
  const n = src.length;
  while (i < n) {
    if (src.startsWith('<!--', i)) {
      const e = src.indexOf('-->', i);
      if (e < 0) { err('WXML 注释未闭合：' + rel(file)); return tags; }
      i = e + 3; continue;
    }
    if (src[i] !== '<') { i++; continue; }
    // 解析一个标签，注意属性值里可能含 > （如 {{a > b}}）
    let j = i + 1;
    let q = null;
    let brace = 0;
    while (j < n) {
      const c = src[j];
      if (q) { if (c === q) q = null; }
      else if (c === '"' || c === "'") q = c;
      else if (c === '{' && src[j + 1] === '{') { brace++; j++; }
      else if (c === '}' && src[j + 1] === '}' && brace > 0) { brace--; j++; }
      else if (c === '>' && brace === 0) break;
      j++;
    }
    if (j >= n) { err('WXML 标签未闭合（<' + src.slice(i + 1, i + 20).replace(/\n/g, ' ') + '…）：' + rel(file)); return tags; }
    const raw = src.slice(i + 1, j);
    i = j + 1;
    const m = /^(\/?)([a-zA-Z][\w-]*)([\s\S]*?)(\/?)$/.exec(raw);
    if (!m) { err('WXML 标签无法解析：<' + raw.slice(0, 30) + '> ' + rel(file)); continue; }
    const closing = m[1] === '/';
    const name = m[2];
    const attrs = m[3];
    const selfClose = m[4] === '/';
    if (closing) {
      const top = stack.pop();
      if (top !== name) { err('WXML 标签不配平：期望 </' + top + '> 实际 </' + name + '>  ' + rel(file)); return tags; }
    } else {
      tags.push({ name, attrs });
      if (!selfClose) stack.push(name);
    }
  }
  if (stack.length) err('WXML 有未闭合标签：' + stack.join(',') + '  ' + rel(file));
  return tags;
}

function definedInJs(js, name) {
  const re = new RegExp('(^|[\\s,{;])(async\\s+)?' + name + '\\s*(\\(|:)', 'm');
  return re.test(js);
}

files.filter((f) => f.endsWith('.wxml')).forEach((f) => {
  const src = fs.readFileSync(f, 'utf8');
  const tags = scanWxml(src, f);
  const jsFile = f.replace(/\.wxml$/, '.js');
  const js = exists(jsFile) ? fs.readFileSync(jsFile, 'utf8') : '';

  tags.forEach((t) => {
    const re = /\b(?:bind|catch|capture-bind|capture-catch|mut-bind)(?::|)([\w-]+)\s*=\s*"([^"]*)"/g;
    let m;
    while ((m = re.exec(t.attrs))) {
      const handler = m[2].trim();
      if (!handler || handler.indexOf('{{') >= 0) continue;
      if (!/^[A-Za-z_$][\w$]*$/.test(handler)) { err('事件处理函数名不合法 "' + handler + '"：' + rel(f)); continue; }
      if (!js) { err('缺少 JS 却有事件绑定：' + rel(f)); break; }
      if (!definedInJs(js, handler)) err('事件处理函数未定义：' + handler + '（' + rel(f) + '）');
    }
    // 本地图片
    const im = /\bsrc\s*=\s*"([^"{]+)"/.exec(t.attrs);
    if (im && t.name === 'image' && /^\//.test(im[1])) {
      if (!exists(path.join(ROOT, im[1]))) err('图片不存在：' + im[1] + '（' + rel(f) + '）');
    }
  });
  // 带 {{ }} 的 src 默认值（组件 properties）不检查；JS 里写死的 /images/ 路径单独检查
});

/* 6b. wxss url() 与 js 里的 /images/ 路径 */
files.filter((f) => f.endsWith('.wxss')).forEach((f) => {
  const src = fs.readFileSync(f, 'utf8');
  const re = /url\(\s*['"]?([^'")]+)['"]?\s*\)/g;
  let m;
  while ((m = re.exec(src))) {
    if (/^(data:|https?:)/.test(m[1])) continue;
    const p = m[1].startsWith('/') ? path.join(ROOT, m[1]) : path.resolve(path.dirname(f), m[1]);
    if (!exists(p)) err('wxss 引用的图片不存在：' + m[1] + '（' + rel(f) + '）');
  }
});
files.filter((f) => f.endsWith('.js')).forEach((f) => {
  const src = fs.readFileSync(f, 'utf8');
  const re = /['"`](\/images\/[\w./-]+)['"`]/g;
  let m;
  while ((m = re.exec(src))) {
    if (!exists(path.join(ROOT, m[1]))) err('JS 引用的图片不存在：' + m[1] + '（' + rel(f) + '）');
  }
});

/* 7. usingComponents */
files.filter((f) => f.endsWith('.json')).forEach((f) => {
  let j;
  try { j = JSON.parse(fs.readFileSync(f, 'utf8')); } catch (e) { return; }
  const uc = j.usingComponents;
  if (!uc) return;
  Object.keys(uc).forEach((k) => {
    const base = uc[k].startsWith('/') ? path.join(ROOT, uc[k]) : path.resolve(path.dirname(f), uc[k]);
    triples.forEach((ext) => {
      if (!exists(base + '.' + ext)) err('组件缺文件：' + uc[k] + '.' + ext + '（' + rel(f) + ' → ' + k + '）');
    });
  });
});

const BUILTIN = new Set(['scroll-view', 'swiper-item', 'movable-view', 'movable-area', 'cover-view', 'cover-image', 'match-media', 'page-meta', 'navigation-bar', 'rich-text', 'functional-page-navigator', 'live-player', 'live-pusher', 'web-view', 'open-data', 'share-element', 'grid-view', 'list-view', 'sticky-header', 'sticky-section', 'native-component', 'root-portal', 'page-container', 'voip-room']);
/* 8. 组件/页面使用到的自定义标签都已在 json 注册 */
files.filter((f) => f.endsWith('.wxml')).forEach((f) => {
  const jsonFile = f.replace(/\.wxml$/, '.json');
  let uc = {};
  try { uc = JSON.parse(fs.readFileSync(jsonFile, 'utf8')).usingComponents || {}; } catch (e) { /* ignore */ }
  const src = fs.readFileSync(f, 'utf8');
  const re = /<([a-z][a-z0-9]*-[a-z0-9-]*)[\s>/]/g;
  let m;
  while ((m = re.exec(src))) {
    if (BUILTIN.has(m[1])) continue;
    if (!uc[m[1]]) err('WXML 使用了未注册的自定义组件 <' + m[1] + '>：' + rel(f));
  }
});


/* 8b. 微信接口限制：浏览器里测不出来，真机才报错 */
files.filter((f) => f.endsWith('.js')).forEach((f) => {
  const src = fs.readFileSync(f, 'utf8');
  (src.match(/itemList:\s*\[[^\]]*\]/g) || []).forEach((m) => { if (m.split(',').length > 6) err('操作菜单最多 6 项：' + rel(f)); });
  let m;
  const re = /confirm\(([^\n]*?)'([^']+)'\)\.then/g;
  while ((m = re.exec(src))) if (m[2].length > 4) err('弹窗按钮最多 4 个字「' + m[2] + '」：' + rel(f));
  if (/setData\(\{\s*\['[\w.]*\.'\s*\+/.test(src)) err('setData 路径里拼了变量键，数字开头会出错：' + rel(f));
});

/* 9. 上线/隐私/适老 lint */
files.filter((f) => f.endsWith('.js')).forEach((f) => {
  const src = fs.readFileSync(f, 'utf8');
  if (/console\.(log|info|debug|error)\s*\(/.test(src)) err('不要用 console.log/info/debug/error（避免泄露对话内容或 token）：' + rel(f));
});
files.filter((f) => f.endsWith('.wxss')).forEach((f) => {
  const src = fs.readFileSync(f, 'utf8');
  const re = /font-size:\s*(\d+)rpx/g;
  let m;
  while ((m = re.exec(src))) {
    if (Number(m[1]) < 24 && !/\.dot\b/.test(src.slice(Math.max(0, m.index - 80), m.index))) warns.push('字号偏小（' + m[1] + 'rpx，建议 ≥ 24rpx）：' + rel(f));
  }
});
try {
  const cfg = fs.readFileSync(path.join(ROOT, 'utils/config.js'), 'utf8');
  if (!/getAccountInfoSync/.test(cfg)) err('utils/config.js 未按 envVersion 区分 baseUrl');
  const pc = JSON.parse(fs.readFileSync(path.join(ROOT, 'project.config.json'), 'utf8'));
  if (/secret|password|token/i.test(JSON.stringify(pc))) err('project.config.json 疑似含有私密信息');
  if (!/X-Trace-Id/.test(fs.readFileSync(path.join(ROOT, 'utils/request.js'), 'utf8'))) err('utils/request.js 缺少 X-Trace-Id');
  const hold = (m) => (RELEASE ? errors : warns).push(m);
  if (!/^wx[0-9a-f]{16}$/.test(pc.appid)) hold('project.config.json 的 appid 仍是 touristappid（体验版/正式版前必须换成正式 appid）');
  if (RELEASE && !/trialKey: ''/.test(cfg)) err('正式包里不能带试用口令');
  if (!/PROD_BASE_URL = 'https:\/\//.test(cfg)) hold('正式域名必须是 https');
  if (/example\.com/.test(cfg)) hold('utils/config.js 里还是占位域名：上线前换成正式 https 域名');
} catch (e) { err('上线配置检查失败：' + e.message); }

/* 结果 */
const pageCount = appJson ? appJson.pages.length : 0;
console.log('检查文件数：' + files.length + '，页面数：' + pageCount);
warns.forEach((w) => console.log('⚠️  ' + w));
if (errors.length) {
  console.log('\n❌ 发现 ' + errors.length + ' 个问题：');
  errors.forEach((e) => console.log('  - ' + e));
  process.exit(1);
}
console.log('✅ 自检通过：页面四件套 / JSON / JS 语法 / WXML 配平 / 事件函数 / 图片 / 组件引用 均正常');
