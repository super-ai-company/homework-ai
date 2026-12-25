export class ApiError extends Error { constructor(public status: number, message: string) { super(message); } }
let csrf = '';
async function token() { csrf = (await call<{ token: string }>('GET', '/auth/csrf')).token; }
export async function call<T>(method: string, path: string, body?: unknown, form = false): Promise<T> {
  if (method !== 'GET' && !csrf) await token();
  const res = await fetch('/api/admin' + path, {
    method, credentials: 'same-origin',
    headers: { ...(method === 'GET' ? {} : { 'X-XSRF-TOKEN': csrf }), 'Content-Type': form ? 'application/x-www-form-urlencoded' : 'application/json' },
    body: body === undefined ? undefined : form ? new URLSearchParams(body as Record<string, string>) : JSON.stringify(body),
  });
  const json = res.status === 204 ? {} : await res.json().catch(() => ({}));
  if (!res.ok) { if (res.status === 403) csrf = ''; throw new ApiError(res.status, json.message || '请求失败，请重试'); }
  return json.data;
}
export async function login(password: string) { csrf = ''; await call('POST', '/auth/login', { username: 'admin', password }, true); csrf = ''; }
export async function logout() { await call('POST', '/auth/logout'); csrf = ''; }
export interface Overview {
  users: number; activeUsers: number; mistakes: { total: number; mastered: number }; practices: { total: number; passed: number; missed: number }; openFeedback: number;
  pages: { total: number; done: number; failed: number; running: number };
  items: { total: number; wrong: number; unsure: number; fixed: number; added: number };
  daily: { day: string; pages: number; users: number; failed: number }[];
  ai: { purpose: string; model: string; calls: number; failed: number; avgMs: number; maxMs: number; tokensIn: number; tokensOut: number }[];
  errors: { errorCode: string; n: number }[];
  looks: { total: number; done: number; failed: number; changed: number; found: number };
}
export interface Feedback { id: number; kind: string; aiVerdict: string; userVerdict: string; content: string; reply: string; createdAt: string; no?: string; stem?: string; student?: string; answer?: string; grade?: number; subject?: string; strip?: string; stripRatio?: number; stripBox?: number[] }
