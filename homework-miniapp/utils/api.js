const R = require('./request');
const P = '/api/mp';
const get = (url, data) => R.request({ url: P + url, data });
const send = (method, url, data, timeout) => R.request({ method, url: P + url, data: data || {}, timeout });

module.exports = {
  fileUrl: R.fileUrl,
  config: () => get('/config'),
  me: () => get('/me'),
  deleteMe: () => send('DELETE', '/me').then((r) => { R.clearToken(); return r; }),
  saveChild: (id, data) => (id ? send('PUT', '/children/' + id, data) : send('POST', '/children', data)),
  deleteChild: (id) => send('DELETE', '/children/' + id),
  createHomework: (childId) => send('POST', '/homeworks', { childId }),
  uploadPage: (id, pageNo, filePath) => R.request({ url: P + '/homeworks/' + id + '/pages', filePath, data: { pageNo: String(pageNo) } }),
  submit: (id) => send('POST', '/homeworks/' + id + '/submit'),
  homeworks: (childId, before) => get('/homeworks', { childId, before: before || 0 }),
  homework: (id) => get('/homeworks/' + id),
  deleteHomework: (id) => send('DELETE', '/homeworks/' + id),
  retryPage: (id) => send('POST', '/pages/' + id + '/retry'),
  item: (id) => get('/items/' + id),
  exportPage: (id) => get('/pages/' + id + '/export'),
  exportSheet: (childId, subject) => get('/mistakes/export', { childId, subject }),
  fix: (id, verdict) => send('PUT', '/items/' + id + '/verdict', { verdict }),
  explain: (id) => send('POST', '/items/' + id + '/explain', {}, 95000),
  practice: (id) => send('POST', '/items/' + id + '/practice', {}, 95000),
  mistakes: (q) => get('/mistakes', q),
  master: (id, mastered) => send('PUT', '/mistakes/' + id, { mastered }),
  feedback: (content) => send('POST', '/feedback', { content })
};
