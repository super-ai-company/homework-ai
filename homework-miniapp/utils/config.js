/** 正式域名必须是 https、已备案，并加到公众平台「服务器域名」的 request / uploadFile / downloadFile。 */
const PROD_BASE_URL = 'https://homework.example.com';
const DEV_BASE_URL = 'http://127.0.0.1:19130';

function env() {
  try { return wx.getAccountInfoSync().miniProgram.envVersion || 'release'; } catch (e) { return 'release'; }
}
function baseUrl() {
  if (env() !== 'develop') return PROD_BASE_URL;
  // 真机预览访问不到电脑的 127.0.0.1：调试面板执行 wx.setStorageSync('dev_base_url','http://电脑IP:19130')，只在开发版生效
  let o = '';
  try { o = wx.getStorageSync('dev_base_url'); } catch (e) { o = ''; }
  return /^https?:\/\/\S+$/.test(o) ? o.replace(/\/+$/, '') : DEV_BASE_URL;
}
// trialKey：没有正式 AppID 时的试用口令，由打包脚本写进试用版；服务端配好 AppID 后不再起作用。正式包由 tools/wx-upload.sh 清空
module.exports = { baseUrl: baseUrl(), version: '1.4.0', trialKey: 'dev' };
