<script setup lang="ts">
import {computed, onUnmounted, ref, watch} from 'vue'
import {ApiError} from '../../api/auth'
import {
  actOnMyFeedback, categoryLabel, createFeedback, FEEDBACK_CATEGORY_OPTIONS, getMyFeedback, listMyFeedback,
  newFeedbackRequestId, statusLabel,
  type FeedbackCategory, type FeedbackDetail, type FeedbackTicket, type UserFeedbackAction,
} from '../../api/feedback'
import {useAuthStore} from '../../stores/auth'
import FeedbackThread from './FeedbackThread.vue'
import {
  clearPendingRequest, codePointLength, describeFeedbackError, formatFeedbackTime, isDefinitiveFailure, pendingKey,
  reserveRequestId, validateCreateForm, validateReplyBody, type PendingAction,
} from './feedbackView'

const auth = useAuthStore()
const tickets = ref<FeedbackTicket[]>([])
const detail = ref<FeedbackDetail | null>(null)
const listLoading = ref(false)
const listError = ref('')
const detailLoading = ref(false)
const detailError = ref('')
const creating = ref(false)
const actionBusy = ref<UserFeedbackAction | null>(null)
const form = ref<{subject: string;category: FeedbackCategory;body: string}>({subject: '', category: 'BUG', body: ''})
const formErrors = ref<string[]>([])
const createError = ref('')
const createNotice = ref('')
const replyBody = ref('')
const replyError = ref('')
const actionError = ref('')
const actionNotice = ref('')
const pendingCreate = ref<{requestId: string;subject: string;category: FeedbackCategory;body: string} | null>(null)
const pendingActions = ref<Record<string, PendingAction>>({})
let generation = 0

const bodyCount = computed(() => codePointLength(form.value.body))
const replyCount = computed(() => codePointLength(replyBody.value))
const hasPendingCreate = computed(() => pendingCreate.value !== null)
const selectedId = computed(() => detail.value?.ticket.ticketId ?? '')
const isClosed = computed(() => detail.value?.ticket.status === 'CLOSED')

function resetState() {
  tickets.value = []
  detail.value = null
  listLoading.value = false
  listError.value = ''
  detailLoading.value = false
  detailError.value = ''
  creating.value = false
  actionBusy.value = null
  form.value = {subject: '', category: 'BUG', body: ''}
  formErrors.value = []
  createError.value = ''
  createNotice.value = ''
  replyBody.value = ''
  replyError.value = ''
  actionError.value = ''
  actionNotice.value = ''
  pendingCreate.value = null
  pendingActions.value = {}
}

async function loadList() {
  if (listLoading.value) return
  const current = generation
  listLoading.value = true
  listError.value = ''
  try {
    const data = await listMyFeedback()
    if (current !== generation) return
    tickets.value = data.items
  } catch (reason) {
    if (current !== generation) return
    listError.value = describeFeedbackError(reason)
  } finally {
    if (current === generation) listLoading.value = false
  }
}

async function submitCreate() {
  if (creating.value) return
  const subject = form.value.subject.trim()
  const category = form.value.category
  const body = form.value.body.trim()
  formErrors.value = validateCreateForm({subject, category, body})
  createError.value = ''
  createNotice.value = ''
  if (formErrors.value.length) return
  const reusable = pendingCreate.value
    && pendingCreate.value.subject === subject
    && pendingCreate.value.category === category
    && pendingCreate.value.body === body
  const requestId = reusable && pendingCreate.value ? pendingCreate.value.requestId : newFeedbackRequestId()
  pendingCreate.value = {requestId, subject, category, body}
  const current = generation
  creating.value = true
  try {
    const created = await createFeedback({requestId, subject, category, body})
    if (current !== generation) return
    pendingCreate.value = null
    formErrors.value = []
    form.value = {subject: '', category: 'BUG', body: ''}
    detail.value = created
    detailError.value = ''
    actionError.value = ''
    actionNotice.value = ''
    createNotice.value = '反馈已提交，等待管理员受理。'
    await loadList()
  } catch (reason) {
    if (current !== generation) return
    const definitive = isDefinitiveFailure(reason)
    if (definitive) pendingCreate.value = null
    createError.value = describeFeedbackError(reason) + (definitive ? '' : ' 内容不变再次提交将沿用原请求编号。')
  } finally {
    if (current === generation) creating.value = false
  }
}

async function openTicket(ticketId: string) {
  if (detailLoading.value) return
  const current = generation
  detailLoading.value = true
  detailError.value = ''
  actionError.value = ''
  actionNotice.value = ''
  replyError.value = ''
  try {
    const data = await getMyFeedback(ticketId)
    if (current !== generation) return
    detail.value = data
    replyBody.value = ''
  } catch (reason) {
    if (current !== generation) return
    detailError.value = describeFeedbackError(reason)
    if (reason instanceof ApiError && [401, 403, 404].includes(reason.status)) detail.value = null
    if (reason instanceof ApiError && reason.status === 404) await loadList()
  } finally {
    if (current === generation) detailLoading.value = false
  }
}

async function submitAction(action: UserFeedbackAction) {
  if (actionBusy.value !== null || !detail.value) return
  const ticket = detail.value.ticket
  const body = action === 'REPLY' ? replyBody.value.trim() : undefined
  actionError.value = ''
  actionNotice.value = ''
  if (action === 'REPLY') {
    const problem = validateReplyBody(body ?? '')
    replyError.value = problem
    if (problem) return
  } else {
    replyError.value = ''
  }
  const key = pendingKey(ticket.ticketId, action)
  const reserved = reserveRequestId(pendingActions.value, key, body, newFeedbackRequestId)
  pendingActions.value = reserved.pending
  const requestId = reserved.requestId
  const current = generation
  actionBusy.value = action
  try {
    const data = action === 'REPLY'
      ? await actOnMyFeedback(ticket.ticketId, {requestId, action, body: body ?? '', expectedRevision: ticket.revision})
      : await actOnMyFeedback(ticket.ticketId, {requestId, action, expectedRevision: ticket.revision})
    if (current !== generation) return
    pendingActions.value = clearPendingRequest(pendingActions.value, key, requestId)
    detail.value = data
    replyBody.value = ''
    replyError.value = ''
    actionNotice.value = action === 'REPLY' ? '回复已提交。' : action === 'CLOSE' ? '工单已关闭，如需继续可重新反馈。' : '工单已重新打开。'
    await loadList()
  } catch (reason) {
    if (current !== generation) return
    const definitive = isDefinitiveFailure(reason)
    if (definitive) pendingActions.value = clearPendingRequest(pendingActions.value, key, requestId)
    actionError.value = describeFeedbackError(reason) + (definitive ? '' : ' 内容不变再次提交将沿用原请求编号。')
    if (definitive && reason instanceof ApiError && (reason.code === 'FEEDBACK_REVISION_CONFLICT' || reason.code === 'FEEDBACK_STATUS_INVALID')) {
      // 版本冲突或状态已变化：刷新最新工单与列表，避免继续基于旧 revision 操作。
      const latest = await getMyFeedback(ticket.ticketId).catch(() => null)
      if (current !== generation) return
      if (latest) detail.value = latest
      await loadList()
      actionError.value = reason.code === 'FEEDBACK_REVISION_CONFLICT'
        ? '工单已被更新，已刷新最新状态，请确认后重试。'
        : '当前工单状态不支持该操作，已刷新最新状态。'
    } else if (reason instanceof ApiError && reason.status === 404) {
      detail.value = null
      await loadList()
    }
  } finally {
    if (current === generation) actionBusy.value = null
  }
}

watch(() => auth.profile?.userId, userId => {
  generation++
  resetState()
  if (userId) void loadList()
}, {immediate: true})

onUnmounted(() => { generation++ })
</script>

<template>
  <main class="feedback-page">
    <header class="feedback-head">
      <p class="eyebrow">用户反馈</p>
      <h1>反馈与建议</h1>
      <p class="lead">提交功能异常、数据问题或改进建议；管理员受理与回复后，可在这里继续补充、关闭或重新反馈。普通用户仅能查看自己的工单，请勿填写密码、密钥或他人隐私信息。</p>
      <p class="hint">状态说明：待受理 → 已受理 → 已回复 → 已关闭。你追加回复后工单会重新回到待受理，等待管理员再次查看。</p>
    </header>

    <section class="card" aria-labelledby="feedback-create-heading">
      <h2 id="feedback-create-heading">提交反馈</h2>
      <form class="create-form" novalidate @submit.prevent="submitCreate">
        <div class="field">
          <label for="feedback-subject">主题</label>
          <input id="feedback-subject" v-model="form.subject" type="text" maxlength="120" autocomplete="off" placeholder="用一句话概括问题或建议">
        </div>
        <div class="field">
          <label for="feedback-category">分类</label>
          <select id="feedback-category" v-model="form.category">
            <option v-for="option in FEEDBACK_CATEGORY_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
          </select>
        </div>
        <div class="field">
          <label for="feedback-body">详细描述</label>
          <textarea id="feedback-body" v-model="form.body" rows="5" maxlength="2000" placeholder="描述出现问题的页面、操作步骤与期望结果"></textarea>
          <span class="counter">{{ bodyCount }} / 2000</span>
        </div>
        <div class="action-row">
          <button type="submit" :disabled="creating">{{ creating ? '正在提交…' : '提交反馈' }}</button>
        </div>
      </form>
      <p v-if="hasPendingCreate" class="hint pending-hint">上次提交结果未确认；内容不变再次提交将沿用原请求编号，避免重复创建工单。</p>
      <ul v-if="formErrors.length" class="errors" role="alert">
        <li v-for="problem in formErrors" :key="problem">{{ problem }}</li>
      </ul>
      <p v-if="createError" class="error create-error" role="alert">{{ createError }}</p>
      <p v-if="createNotice" class="notice create-notice" role="status">{{ createNotice }}</p>
    </section>

    <section class="card" aria-labelledby="feedback-list-heading" :aria-busy="listLoading">
      <div class="section-head">
        <h2 id="feedback-list-heading">我的反馈</h2>
        <button type="button" :disabled="listLoading" @click="loadList">刷新列表</button>
      </div>
      <p v-if="listLoading" class="list-loading" role="status">正在加载反馈列表…</p>
      <div v-else-if="listError" class="list-error" role="alert">
        <p>{{ listError }}</p>
        <button type="button" @click="loadList">重新加载</button>
      </div>
      <p v-else-if="!tickets.length" class="empty">暂无反馈记录，先在上方提交一条。</p>
      <ul v-else class="ticket-list" aria-label="我的反馈列表">
        <li v-for="ticket in tickets" :key="ticket.ticketId" class="ticket-item" :class="{selected: selectedId === ticket.ticketId}">
          <button type="button" class="ticket-open" :aria-current="selectedId === ticket.ticketId ? 'true' : undefined" @click="openTicket(ticket.ticketId)">
            <span class="ticket-subject">{{ ticket.subject }}</span>
            <span class="ticket-meta">
              <span>{{ categoryLabel(ticket.category) }}</span>
              <span class="status">{{ statusLabel(ticket.status) }}</span>
              <span>更新于 {{ formatFeedbackTime(ticket.updatedAt) }}</span>
            </span>
          </button>
        </li>
      </ul>
    </section>

    <section class="card ticket-detail" aria-labelledby="feedback-detail-heading" :aria-busy="detailLoading">
      <h2 id="feedback-detail-heading">工单详情</h2>
      <p v-if="detailLoading" class="detail-loading" role="status">正在加载工单详情…</p>
      <p v-if="detailError" class="error detail-error" role="alert">{{ detailError }}</p>
      <p v-if="!detail && !detailLoading && !detailError" class="empty">从上方列表选择一条反馈，查看沟通记录与后续操作。</p>
      <template v-if="detail">
        <header class="ticket-head">
          <h3>{{ detail.ticket.subject }}</h3>
          <p class="ticket-meta">
            <span>分类：{{ categoryLabel(detail.ticket.category) }}</span>
            <span>状态：{{ statusLabel(detail.ticket.status) }}</span>
            <span>版本：{{ detail.ticket.revision }}</span>
            <span>提交于 {{ formatFeedbackTime(detail.ticket.createdAt) }}</span>
            <span>更新于 {{ formatFeedbackTime(detail.ticket.updatedAt) }}</span>
          </p>
          <p v-if="detail.ticket.closedAt" class="ticket-meta">关闭时间：{{ formatFeedbackTime(detail.ticket.closedAt) }}</p>
        </header>
        <FeedbackThread :messages="detail.messages" />
        <p v-if="actionNotice" class="notice action-notice" role="status">{{ actionNotice }}</p>
        <p v-if="actionError" class="error action-error" role="alert">{{ actionError }}</p>
        <div v-if="!isClosed" class="action-panel">
          <div class="field">
            <label for="feedback-reply">追加回复</label>
            <textarea id="feedback-reply" v-model="replyBody" rows="4" maxlength="2000" placeholder="补充问题现象、复现步骤或截图说明"></textarea>
            <span class="counter">{{ replyCount }} / 2000</span>
          </div>
          <p v-if="replyError" class="error reply-error" role="alert">{{ replyError }}</p>
          <div class="action-row">
            <button type="button" data-action="REPLY" :disabled="actionBusy !== null" @click="submitAction('REPLY')">{{ actionBusy === 'REPLY' ? '正在发送…' : '发送回复' }}</button>
            <button type="button" data-action="CLOSE" :disabled="actionBusy !== null" @click="submitAction('CLOSE')">{{ actionBusy === 'CLOSE' ? '正在关闭…' : '关闭工单' }}</button>
          </div>
          <p class="hint">关闭后不可继续回复；如问题仍未解决，可在关闭后点击“重新反馈”重新打开。</p>
        </div>
        <div v-else class="action-panel">
          <p class="hint">工单已关闭。如问题仍未解决，可重新反馈重新打开。</p>
          <div class="action-row">
            <button type="button" data-action="REOPEN" :disabled="actionBusy !== null" @click="submitAction('REOPEN')">{{ actionBusy === 'REOPEN' ? '正在重新打开…' : '重新反馈' }}</button>
          </div>
        </div>
      </template>
    </section>
  </main>
</template>

<style scoped>
.feedback-page{max-width:960px;margin:auto;padding:clamp(16px,4vw,32px)}
.feedback-head{margin-bottom:8px}
.eyebrow{font-size:13px;font-weight:600;color:var(--accent);margin:0}
h1{font-size:clamp(24px,4vw,30px);line-height:1.3;margin:4px 0 10px}
.lead{font-size:14px;color:var(--muted);line-height:1.7;margin:0 0 8px;overflow-wrap:anywhere}
.hint{color:var(--muted);font-size:13px;line-height:1.6;margin:8px 0 0;overflow-wrap:anywhere}
.card{min-width:0;margin-block:12px;padding:16px;border:1px solid var(--border);border-radius:8px;background:var(--surface);overflow-wrap:anywhere}
h2{font-size:19px;margin:0 0 10px}
h3{font-size:17px;margin:0 0 6px;overflow-wrap:anywhere}
.section-head{display:flex;flex-wrap:wrap;gap:8px 12px;align-items:center;justify-content:space-between}
.section-head h2{margin:0}
.create-form{display:grid;gap:10px}
.field{display:flex;flex-direction:column;gap:4px;min-width:0}
.field label{font-weight:600}
input,select,textarea,button{font:inherit}
input,select,textarea{width:100%;min-height:44px;padding:8px 10px;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink);box-sizing:border-box}
textarea{resize:vertical;min-height:96px;line-height:1.6}
button{min-height:44px;padding:6px 12px;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink);cursor:pointer}
button:disabled{cursor:not-allowed;opacity:.6}
input:focus-visible,select:focus-visible,textarea:focus-visible,button:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
.counter{color:var(--muted);font-size:12px;text-align:right}
.action-row{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.errors{margin:10px 0 0;padding-left:20px}
.error{color:light-dark(#9b351c,#ffabab);margin:8px 0 0;overflow-wrap:anywhere}
.notice{color:light-dark(#1f5c33,#9fe0b0);margin:8px 0 0;overflow-wrap:anywhere}
.empty{color:var(--muted);margin:0}
.list-error p{margin:0 0 8px}
.ticket-list{list-style:none;margin:10px 0 0;padding:0;display:grid;gap:8px}
.ticket-item{min-width:0}
.ticket-open{display:grid;gap:4px;width:100%;text-align:left;padding:10px 12px}
.ticket-item.selected .ticket-open{border-color:var(--accent);box-shadow:0 0 0 1px var(--accent) inset}
.ticket-subject{font-weight:600;overflow-wrap:anywhere}
.ticket-meta{display:flex;flex-wrap:wrap;gap:2px 10px;margin:0;color:var(--muted);font-size:13px;overflow-wrap:anywhere}
.ticket-meta .status{font-weight:600;color:var(--ink)}
.ticket-head{margin:0 0 12px}
.ticket-detail{display:grid;gap:4px}
.action-panel{margin-top:14px;display:grid;gap:10px;border-top:1px solid var(--border);padding-top:12px}
@media(max-width:620px){
  .feedback-page{padding:18px 14px 56px}
  .action-row{flex-direction:column;align-items:stretch}
  .action-row button{width:100%}
  .section-head{align-items:stretch;flex-direction:column}
  .section-head button{width:100%}
}
</style>
