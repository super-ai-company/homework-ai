<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { ApiError, call, login, logout, type Feedback, type Overview } from './api';

const state = ref<'loading' | 'login' | 'in'>('loading');
const view = ref(location.hash === '#feedback' ? 'feedback' : 'overview');
const password = ref(''), busy = ref(false), days = ref(7), data = ref<Overview | null>(null);
const fb = reactive({ handled: false, kind: '', page: 1, total: 0, list: [] as Feedback[] });
const VERDICT: Record<string, string> = { correct: '对', wrong: '错', blank: '没写', unsure: '拿不准' };
/** 家长改了什么，一句话说清 */
const told = (f: Feedback) => f.aiVerdict === 'none' ? `AI 漏批，家长补成「${VERDICT[f.userVerdict]}」` : f.userVerdict === 'skip' ? `AI 判「${VERDICT[f.aiVerdict]}」，家长说不是作答，去掉了` : f.aiVerdict === f.userVerdict ? `判定没变，家长改了字` : `AI 判「${VERDICT[f.aiVerdict]}」，家长改成「${VERDICT[f.userVerdict]}」`;
const PURPOSE: Record<string, string> = { grade: '第一遍批', recheck: '再细看一遍', explain: '复核和讲解', practice: '出练习题', essay: '作文复核和点评', fixed: '家长改过的写讲解' };
const ERR: Record<string, string> = { BLURRY: '照片模糊', NOT_HOMEWORK: '不是作业', INTERNAL: '系统异常', AI_TIMEOUT: '模型超时', AI_CONNECT: '连不上模型', AI_WRONG_MODEL: '网关换了没评测过的模型', AI_BREAKER_OPEN: '模型连续失败，暂停中', AI_RATE_LIMITED: '模型限流', AI_NOT_CONFIGURED: '模型没配置', AI_TRUNCATED: '模型输出被截断', AI_BAD_JSON: '模型输出格式不对', AI_BUSY: '排队太久' };
const rate = (a: number, b: number) => (b ? ((a / b) * 100).toFixed(1) + '%' : '-');
const facts = computed(() => data.value ? [
  { k: '批改页数', v: data.value.pages.total, s: `完成 ${data.value.pages.done}，进行中 ${data.value.pages.running}` },
  { k: '失败率', v: rate(data.value.pages.failed, data.value.pages.total), s: `${data.value.pages.failed} 页没批成` },
  { k: '家长改判率', v: rate(data.value.items.fixed, data.value.items.total), s: `${data.value.items.total} 处里改了 ${data.value.items.fixed} 处，其中漏批补上 ${data.value.items.added} 处` },
  { k: '拿不准', v: rate(data.value.items.unsure, data.value.items.total), s: `判错 ${data.value.items.wrong} 处` },
  { k: '错题弄懂率', v: rate(data.value.mistakes.mastered, data.value.mistakes.total), s: `${data.value.mistakes.total} 道里弄懂 ${data.value.mistakes.mastered} 道；练习 ${data.value.practices.total} 道，做对 ${data.value.practices.passed} 道` },
  { k: '使用人数', v: data.value.activeUsers, s: `累计 ${data.value.users} 人` },
] : []);

function oops(e: unknown) {
  if (e instanceof ApiError && e.status === 401 && state.value !== 'login') { state.value = 'login'; return; }
  ElMessage.error(e instanceof Error ? e.message : '请求失败，请重试');
}
async function load() {
  busy.value = true;
  try {
    if (view.value === 'overview') data.value = await call<Overview>('GET', '/overview?days=' + days.value);
    else Object.assign(fb, await call<{ list: Feedback[]; total: number }>('GET', `/feedback?handled=${fb.handled}&kind=${fb.kind}&page=${fb.page}`));
  } catch (e) { oops(e); } finally { busy.value = false; }
}
async function enter() {
  if (!password.value) return;
  busy.value = true;
  try { await login(password.value); password.value = ''; state.value = 'in'; await load(); } catch (e) { ElMessage.error(e instanceof Error ? e.message : '登录失败'); } finally { busy.value = false; }
}
async function leave() { try { await logout(); } finally { state.value = 'login'; } }
async function handle(f: Feedback) {
  try {
    const { value } = await ElMessageBox.prompt('可以写一句处理说明，只有后台能看到', '标为已处理', { inputPlaceholder: '例如：手写 7 被认成 1，已加入评测卷', confirmButtonText: '标为已处理', cancelButtonText: '取消' });
    await call('PUT', '/feedback/' + f.id, { note: value || '' });
    ElMessage.success('已处理'); await load();
  } catch (e) { if (e !== 'cancel' && e !== 'close') oops(e); }
}
watch(view, (v) => { location.hash = v; load(); });
watch(days, load);
watch(() => [fb.handled, fb.kind], () => { fb.page = 1; load(); });
onMounted(async () => { try { await call('GET', '/auth/me'); state.value = 'in'; load(); } catch { state.value = 'login'; } });
</script>

<template>
  <main v-if="state === 'login'" class="login">
    <form @submit.prevent="enter">
      <h1>红勾勾管理后台</h1>
      <el-input v-model="password" type="password" show-password size="large" placeholder="管理员密码" aria-label="管理员密码" autocomplete="current-password" autofocus />
      <el-button type="primary" size="large" native-type="submit" :loading="busy" data-testid="login">登录</el-button>
    </form>
  </main>
  <template v-else-if="state === 'in'">
    <header><h1>红勾勾</h1>
      <el-radio-group v-model="view"><el-radio-button value="overview">运行情况</el-radio-button><el-radio-button value="feedback">改判和反馈<b v-if="data?.openFeedback" class="n">{{ data.openFeedback }}</b></el-radio-button></el-radio-group>
      <span class="sp" /><el-button text @click="leave">退出</el-button></header>

    <main v-if="view === 'overview'" v-loading="busy && !data" class="page">
      <div class="bar"><el-radio-group v-model="days" size="small"><el-radio-button :value="1">今天</el-radio-button><el-radio-button :value="7">7 天</el-radio-button><el-radio-button :value="30">30 天</el-radio-button></el-radio-group><el-button size="small" :loading="busy" @click="load">刷新</el-button></div>
      <dl class="facts"><div v-for="f in facts" :key="f.k"><dt>{{ f.k }}</dt><dd>{{ f.v }}</dd><small>{{ f.s }}</small></div></dl>
      <section><h2>每天</h2><el-table :data="data?.daily" empty-text="这段时间还没有批改"><el-table-column prop="day" label="日期" min-width="110" /><el-table-column prop="users" label="人数" align="right" /><el-table-column prop="pages" label="页数" align="right" /><el-table-column prop="failed" label="失败" align="right" /></el-table></section>
      <section><h2>模型调用</h2><el-table :data="data?.ai" empty-text="没有调用"><el-table-column label="用途" min-width="110"><template #default="{ row }">{{ PURPOSE[row.purpose] || row.purpose }}</template></el-table-column><el-table-column prop="model" label="模型" min-width="130" /><el-table-column prop="calls" label="次数" align="right" /><el-table-column prop="failed" label="失败" align="right" /><el-table-column label="平均耗时" align="right" min-width="90"><template #default="{ row }">{{ row.avgMs ? (row.avgMs / 1000).toFixed(1) + ' 秒' : '-' }}</template></el-table-column><el-table-column label="输入 / 输出 token" align="right" min-width="170"><template #default="{ row }">{{ row.tokensIn.toLocaleString() }} / {{ row.tokensOut.toLocaleString() }}</template></el-table-column></el-table></section>
      <section v-if="data?.looks.total"><h2>再细看一遍</h2><p class="line">看完 {{ data.looks.done }} 页，其中 {{ data.looks.changed }} 页有补改，一共补改 {{ data.looks.found }} 处；没看成 {{ data.looks.failed }} 页，还在看 {{ data.looks.total - data.looks.done - data.looks.failed }} 页</p></section>
      <section v-if="data?.errors.length"><h2>没批成的原因</h2><el-table :data="data.errors"><el-table-column label="原因"><template #default="{ row }">{{ ERR[row.errorCode] || row.errorCode }}</template></el-table-column><el-table-column prop="n" label="页数" align="right" /></el-table></section>
    </main>

    <main v-else v-loading="busy" class="page">
      <div class="bar"><el-radio-group v-model="fb.handled" size="small"><el-radio-button :value="false">待处理</el-radio-button><el-radio-button :value="true">已处理</el-radio-button></el-radio-group>
        <el-radio-group v-model="fb.kind" size="small"><el-radio-button value="">全部</el-radio-button><el-radio-button value="verdict">改判</el-radio-button><el-radio-button value="suggest">建议</el-radio-button></el-radio-group></div>
      <el-empty v-if="!busy && !fb.list.length" :description="fb.handled ? '还没有处理过的反馈' : '没有待处理的反馈'" />
      <article v-for="f in fb.list" :key="f.id">
        <div v-if="f.strip" class="strip" :style="{ aspectRatio: String(1 / (f.stripRatio || 1)) }"><img :src="f.strip" alt="题目截图" /><i :style="{ left: f.stripBox![0] / 10 + '%', top: f.stripBox![1] / 10 + '%', width: (f.stripBox![2] - f.stripBox![0]) / 10 + '%', height: (f.stripBox![3] - f.stripBox![1]) / 10 + '%' }" /></div>
        <div class="txt">
          <template v-if="f.kind === 'verdict'"><b>{{ told(f) }}</b><p v-if="f.stem">{{ f.stem }}</p><p v-if="f.content">{{ f.content }}</p><p v-else>写的是：{{ f.student || '空' }}　答案：{{ f.answer || '无' }}</p></template>
          <p v-else class="say">{{ f.content }}</p>
          <small>{{ f.createdAt.replace('T', ' ') }}<template v-if="f.grade">　{{ f.grade }} 年级 {{ f.subject }}</template><template v-if="f.reply">　处理说明：{{ f.reply }}</template></small>
        </div>
        <el-button v-if="!fb.handled" @click="handle(f)">已处理</el-button>
      </article>
      <el-pagination v-if="fb.total > 20" v-model:current-page="fb.page" :total="fb.total" :page-size="20" layout="prev, pager, next" @current-change="load" />
    </main>
  </template>
</template>

<style scoped>
.login { min-height: 100vh; display: grid; place-items: center; padding: 24px; } .login form { width: min(340px, 100%); display: grid; gap: 18px; }
header { display: flex; flex-wrap: wrap; align-items: center; gap: 12px 28px; padding: 14px 24px; background: #fff; border-bottom: 1px solid #dde8e2; } .sp { flex: 1; } .n { margin-left: 6px; color: #d9281e; } .is-active .n { color: #ffb4ad; }
.page { max-width: 1080px; margin: 0 auto; padding: 24px; min-height: 60vh; } .bar { display: flex; flex-wrap: wrap; gap: 12px; margin-bottom: 20px; }
.facts { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); margin: 0 0 28px; background: #fff; border-radius: 8px; } .facts div { padding: 18px 20px; } dt { font-size: 13px; color: #51606f; } dd { margin: 2px 0; font-size: 28px; font-weight: 600; font-variant-numeric: tabular-nums; } small { color: #66727f; font-size: 13px; }
section { background: #fff; border-radius: 8px; padding: 18px 20px; margin-bottom: 20px; overflow: hidden; }
article { display: flex; flex-wrap: wrap; align-items: center; gap: 20px; background: #fff; border-radius: 8px; padding: 18px 20px; margin-bottom: 14px; } .strip { position: relative; width: 340px; max-width: 100%; } .strip img { width: 100%; height: 100%; display: block; border-radius: 4px; } .strip i { position: absolute; border: 2px solid #d9281e; border-radius: 6px; } .txt { flex: 1; min-width: 220px; } .txt p { margin: 6px 0; line-height: 1.6; overflow-wrap: anywhere; } .say { white-space: pre-wrap; } .line { margin: 0; }
</style>
