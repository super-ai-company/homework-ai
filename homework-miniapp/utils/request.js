/** 请求封装：静默登录、401 重登重试一次、统一错误文案、追踪号。reject 的错误是 { code, message, status, traceId } */
const config = require('./config');
const TOKEN = 'hw_token';
let logging = null;

function traceId() {
  let s = '';
  for (let i = 0; i < 12; i++) s += Math.floor(Math.random() * 16).toString(16);
  return s;
}
/** 只有试用版要：正式版用微信登录，口令是空的，不生成也不发送设备号 */
function devId() {
  if (!config.trialKey) return '';
  let id = wx.getStorageSync('hw_dev_id');
  if (!id) { id = traceId() + traceId(); wx.setStorageSync('hw_dev_id', id); }
  return config.trialKey + '-' + id;
}
function toError(res, trace) {
  const b = (res && typeof res.data === 'object' && res.data) || {};
  return { code: b.code || 'HTTP_' + res.statusCode, message: b.message || '服务暂时有点忙，请稍后再试', status: res.statusCode, traceId: b.traceId || trace };
}
function netError(err, trace) {
  const slow = ((err && err.errMsg) || '').indexOf('timeout') >= 0;
  return { code: slow ? 'TIMEOUT' : 'NETWORK', message: slow ? '网络有点慢，请再试一次' : '网络没连上，请检查后再试', status: 0, traceId: trace };
}
function raw(o, token) {
  const trace = traceId();
  return new Promise((resolve, reject) => {
    const header = { 'X-Trace-Id': trace, 'X-MP-Token': token || '' };
    const success = (res) => {
      if (typeof res.data === 'string') { try { res.data = JSON.parse(res.data); } catch (e) { /* 不是 JSON，按错误处理 */ } }
      if (res.statusCode >= 200 && res.statusCode < 300 && res.data && res.data.code === 'OK') resolve(res.data.data);
      else reject(toError(res, trace));
    };
    const fail = (e) => reject(netError(e, trace));
    if (o.filePath) wx.uploadFile({ url: config.baseUrl + o.url, filePath: o.filePath, name: 'file', formData: o.data, header, timeout: 60000, success, fail });
    else wx.request({ url: config.baseUrl + o.url, method: o.method || 'GET', data: o.data, header: Object.assign({ 'content-type': 'application/json' }, header), timeout: o.timeout || 20000, success, fail });
  });
}
function login() {
  if (logging) return logging;
  logging = new Promise((resolve) => wx.login({ success: (r) => resolve(r.code || ''), fail: () => resolve('') }))
    .then((code) => raw({ method: 'POST', url: '/api/mp/auth/login', data: { code, devId: devId() } }))
    .then((r) => { wx.setStorageSync(TOKEN, r.token); return r.token; });
  const clear = () => { logging = null; };
  logging.then(clear, clear);
  return logging;
}
function request(o) {
  const token = wx.getStorageSync(TOKEN);
  return (token ? Promise.resolve(token) : login()).then((t) => raw(o, t)).catch((e) => {
    if (e.status !== 401) throw e;
    wx.removeStorageSync(TOKEN);
    return login().then((t) => raw(o, t));
  });
}
/** 图片地址由服务端签名，只补域名 */
function fileUrl(p) { return p ? config.baseUrl + p : ''; }

module.exports = { request, fileUrl, clearToken: () => wx.removeStorageSync(TOKEN) };
