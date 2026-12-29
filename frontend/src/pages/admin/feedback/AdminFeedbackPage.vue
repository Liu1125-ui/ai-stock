<script setup lang="ts">
import {computed, onUnmounted, ref, watch} from 'vue'
import {ApiError} from '../../../api/auth'
import {
  actOnAdminFeedback, categoryLabel, FEEDBACK_STATUS_OPTIONS, getAdminFeedback, listAdminFeedback,
  newFeedbackRequestId, statusLabel,
  type AdminFeedbackAction, type AdminFeedbackDetail, type FeedbackStatus, type FeedbackTicket,
} from '../../../api/feedback'
import {useAuthStore} from '../../../stores/auth'
import FeedbackThread from '../../feedback/FeedbackThread.vue'
import {
  clearPendingRequest, codePointLength, describeFeedbackError, formatFeedbackTime, isDefinitiveFailure, pendingKey,
  reserveRequestId, validateReplyBody, type PendingAction,
} from '../../feedback/feedbackView'

const auth = useAuthStore()
const statusFilter = ref<FeedbackStatus | ''>('')
const tickets = ref<FeedbackTicket[]>([])
const detail = ref<AdminFeedbackDetail | null>(null)
const listLoading = ref(false)
const listError = ref('')
const detailLoading = ref(false)
const detailError = ref('')
const actionBusy = ref<AdminFeedbackAction | null>(null)
const actionError = ref('')
const actionNotice = ref('')
const replyBody = ref('')
const replyError = ref('')
const pendingActions = ref<Record<string, PendingAction>>({})
const apiForbidden = ref(false)
let generation = 0
let listGeneration = 0

const isAdmin = computed(() => auth.profile?.role === 'ADMIN')
const blocked = computed(() => (!!auth.profile && !isAdmin.value) || apiForbidden.value)
const replyCount = computed(() => codePointLength(replyBody.value))
const selectedId = computed(() => detail.value?.ticket.ticketId ?? '')
const isClosed = computed(() => detail.value?.ticket.status === 'CLOSED')
const canAccept = computed(() => detail.value?.ticket.status === 'OPEN')

function resetState() {
  tickets.value = []
  detail.value = null
  listLoading.value = false
  listError.value = ''
  detailLoading.value = false
  detailError.value = ''
  actionBusy.value = null
  actionError.value = ''
  actionNotice.value = ''
  replyBody.value = ''
  replyError.value = ''
  pendingActions.value = {}
}

async function loadList() {
  if (blocked.value) return
  const current = generation
  const token = ++listGeneration
  listLoading.value = true
  listError.value = ''
  try {
    const data = await listAdminFeedback(statusFilter.value)
    if (current !== generation || token !== listGeneration) return
    tickets.value = data.items
    apiForbidden.value = false
  } catch (reason) {
    if (current !== generation || token !== listGeneration) return
    if (reason instanceof ApiError && reason.status === 403) {
      apiForbidden.value = true
      tickets.value = []
    } else {
      listError.value = describeFeedbackError(reason, 'admin')
    }
  } finally {
    if (current === generation && token === listGeneration) listLoading.value = false
  }
}

async function openTicket(ticketId: string) {
  if (detailLoading.value || blocked.value) return
  const current = generation
  detailLoading.value = true
  detailError.value = ''
  actionError.value = ''
  actionNotice.value = ''
  replyError.value = ''
  try {
    const data = await getAdminFeedback(ticketId)
    if (current !== generation) return
    detail.value = data
    replyBody.value = ''
  } catch (reason) {
    if (current !== generation) return
    if (reason instanceof ApiError && reason.status === 403) {
      apiForbidden.value = true
      detail.value = null
    } else {
      detailError.value = describeFeedbackError(reason, 'admin')
      if (reason instanceof ApiError && [401, 404].includes(reason.status)) detail.value = null
      if (reason instanceof ApiError && reason.status === 404) await loadList()
    }
  } finally {
    if (current === generation) detailLoading.value = false
  }
}

async function submitAction(action: AdminFeedbackAction) {
  if (actionBusy.value !== null || !detail.value || blocked.value) return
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
      ? await actOnAdminFeedback(ticket.ticketId, {requestId, action, body: body ?? '', expectedRevision: ticket.revision})
      : await actOnAdminFeedback(ticket.ticketId, {requestId, action, expectedRevision: ticket.revision})
    if (current !== generation) return
    pendingActions.value = clearPendingRequest(pendingActions.value, key, requestId)
    detail.value = data
    replyBody.value = ''
    replyError.value = ''
    actionNotice.value = action === 'ACCEPT' ? '已受理该反馈。' : action === 'REPLY' ? '回复已发送。' : '工单已关闭。'
    await loadList()
  } catch (reason) {
    if (current !== generation) return
    const definitive = isDefinitiveFailure(reason)
    if (definitive) pendingActions.value = clearPendingRequest(pendingActions.value, key, requestId)
    actionError.value = describeFeedbackError(reason, 'admin') + (definitive ? '' : ' 内容不变再次提交将沿用原请求编号。')
    if (reason instanceof ApiError && reason.status === 403) {
      apiForbidden.value = true
      detail.value = null
    } else if (definitive && reason instanceof ApiError && (reason.code === 'FEEDBACK_REVISION_CONFLICT' || reason.code === 'FEEDBACK_STATUS_INVALID')) {
      // 版本冲突或状态已变化：刷新最新工单与列表，避免继续基于旧 revision 操作。
      const latest = await getAdminFeedback(ticket.ticketId).catch(() => null)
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

watch([() => auth.profile?.userId, () => auth.profile?.role], ([userId, role]) => {
  generation++
  listGeneration++
  apiForbidden.value = false
  resetState()
  if (userId && role === 'ADMIN') void loadList()
}, {immediate: true})

onUnmounted(() => { generation++; listGeneration++ })
</script>

<template>
  <main class="feedback-page">
    <header class="feedback-head">
      <p class="eyebrow">管理员工作区</p>
      <h1>反馈管理</h1>
      <p class="lead">查看全部用户反馈，按状态筛选并受理、回复或关闭工单。操作历史记录操作者、动作、前后状态、追踪编号与时间；页面只展示工单与操作记录，不展示邮箱、密码或会话信息。</p>
      <p class="hint">受理只改变工单状态并记录操作历史，不追加消息；回复与关闭会写入操作历史。工单关闭后管理员不可重新打开，用户重新反馈后会回到待受理。</p>
    </header>

    <p v-if="blocked" class="error permission-error" role="alert">仅管理员可以访问反馈管理。</p>
    <p v-else-if="!auth.profile" class="empty">请先登录后使用反馈管理。</p>
    <template v-else>
      <section class="card" aria-labelledby="admin-feedback-list-heading" :aria-busy="listLoading">
        <div class="section-head">
          <h2 id="admin-feedback-list-heading">反馈列表</h2>
          <button type="button" :disabled="listLoading" @click="loadList">刷新列表</button>
        </div>
        <div class="filter-row">
          <label for="admin-feedback-status">状态筛选</label>
          <select id="admin-feedback-status" v-model="statusFilter" :disabled="listLoading" @change="loadList">
            <option value="">全部状态</option>
            <option v-for="option in FEEDBACK_STATUS_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
          </select>
        </div>
        <p v-if="listLoading" class="list-loading" role="status">正在加载反馈列表…</p>
        <div v-else-if="listError" class="list-error" role="alert">
          <p>{{ listError }}</p>
          <button type="button" @click="loadList">重新加载</button>
        </div>
        <p v-else-if="!tickets.length" class="empty">当前筛选条件下暂无反馈工单。</p>
        <ul v-else class="ticket-list" aria-label="全部用户反馈列表">
          <li v-for="ticket in tickets" :key="ticket.ticketId" class="ticket-item" :class="{selected: selectedId === ticket.ticketId}">
            <button type="button" class="ticket-open" :aria-current="selectedId === ticket.ticketId ? 'true' : undefined" @click="openTicket(ticket.ticketId)">
              <span class="ticket-subject">{{ ticket.subject }}</span>
              <span class="ticket-meta">
                <span>{{ categoryLabel(ticket.category) }}</span>
                <span class="status">{{ statusLabel(ticket.status) }}</span>
                <span>版本 {{ ticket.revision }}</span>
                <span>更新于 {{ formatFeedbackTime(ticket.updatedAt) }}</span>
              </span>
              <span class="ticket-owner">用户：{{ ticket.ownerId }}</span>
            </button>
          </li>
        </ul>
      </section>

      <section class="card ticket-detail" aria-labelledby="admin-feedback-detail-heading" :aria-busy="detailLoading">
        <h2 id="admin-feedback-detail-heading">工单详情与操作</h2>
        <p v-if="detailLoading" class="detail-loading" role="status">正在加载工单详情…</p>
        <p v-if="detailError" class="error detail-error" role="alert">{{ detailError }}</p>
        <p v-if="!detail && !detailLoading && !detailError" class="empty">从上方列表选择一条反馈，查看沟通记录、操作历史并处理。</p>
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
            <p class="ticket-meta"><span>用户：{{ detail.ticket.ownerId }}</span><span v-if="detail.ticket.closedAt">关闭时间：{{ formatFeedbackTime(detail.ticket.closedAt) }}</span></p>
          </header>
          <FeedbackThread :messages="detail.messages" :actions="detail.actions" />
          <p v-if="actionNotice" class="notice action-notice" role="status">{{ actionNotice }}</p>
          <p v-if="actionError" class="error action-error" role="alert">{{ actionError }}</p>
          <div v-if="isClosed" class="action-panel">
            <p class="hint">工单已关闭，管理员不可重新打开；用户重新反馈后会回到待受理。</p>
          </div>
          <div v-else class="action-panel">
            <div v-if="canAccept" class="action-row">
              <button type="button" data-action="ACCEPT" :disabled="actionBusy !== null" @click="submitAction('ACCEPT')">{{ actionBusy === 'ACCEPT' ? '正在受理…' : '受理工单' }}</button>
            </div>
            <div class="field">
              <label for="admin-feedback-reply">回复用户</label>
              <textarea id="admin-feedback-reply" v-model="replyBody" rows="4" maxlength="2000" placeholder="说明处理进展、原因或需要用户补充的信息"></textarea>
              <span class="counter">{{ replyCount }} / 2000</span>
            </div>
            <p v-if="replyError" class="error reply-error" role="alert">{{ replyError }}</p>
            <div class="action-row">
              <button type="button" data-action="REPLY" :disabled="actionBusy !== null" @click="submitAction('REPLY')">{{ actionBusy === 'REPLY' ? '正在发送…' : '发送回复' }}</button>
              <button type="button" data-action="CLOSE" :disabled="actionBusy !== null" @click="submitAction('CLOSE')">{{ actionBusy === 'CLOSE' ? '正在关闭…' : '关闭工单' }}</button>
            </div>
            <p class="hint">受理仅改变状态并记录操作历史，不发送消息；回复会向用户追加一条管理员消息；关闭会写入关闭时间。</p>
          </div>
        </template>
      </section>
    </template>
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
.filter-row{display:flex;flex-wrap:wrap;gap:8px;align-items:center;margin:10px 0 0}
.filter-row label{font-weight:600}
.filter-row select{flex:1 1 180px;min-width:0}
.field{display:flex;flex-direction:column;gap:4px;min-width:0}
.field label{font-weight:600}
input,select,textarea,button{font:inherit}
select,textarea{width:100%;min-height:44px;padding:8px 10px;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink);box-sizing:border-box}
textarea{resize:vertical;min-height:96px;line-height:1.6}
button{min-height:44px;padding:6px 12px;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink);cursor:pointer}
button:disabled{cursor:not-allowed;opacity:.6}
select:focus-visible,textarea:focus-visible,button:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
.counter{color:var(--muted);font-size:12px;text-align:right}
.action-row{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.error{color:light-dark(#9b351c,#ffabab);margin:8px 0 0;overflow-wrap:anywhere}
.notice{color:light-dark(#1f5c33,#9fe0b0);margin:8px 0 0;overflow-wrap:anywhere}
.empty{color:var(--muted);margin:0}
.permission-error{margin-top:12px;font-weight:600}
.list-error p{margin:0 0 8px}
.ticket-list{list-style:none;margin:10px 0 0;padding:0;display:grid;gap:8px}
.ticket-item{min-width:0}
.ticket-open{display:grid;gap:4px;width:100%;text-align:left;padding:10px 12px}
.ticket-item.selected .ticket-open{border-color:var(--accent);box-shadow:0 0 0 1px var(--accent) inset}
.ticket-subject{font-weight:600;overflow-wrap:anywhere}
.ticket-meta{display:flex;flex-wrap:wrap;gap:2px 10px;margin:0;color:var(--muted);font-size:13px;overflow-wrap:anywhere}
.ticket-meta .status{font-weight:600;color:var(--ink)}
.ticket-owner{color:var(--muted);font-size:12px;overflow-wrap:anywhere}
.ticket-head{margin:0 0 12px}
.ticket-detail{display:grid;gap:4px}
.action-panel{margin-top:14px;display:grid;gap:10px;border-top:1px solid var(--border);padding-top:12px}
@media(max-width:620px){
  .feedback-page{padding:18px 14px 56px}
  .action-row{flex-direction:column;align-items:stretch}
  .action-row button{width:100%}
  .section-head{align-items:stretch;flex-direction:column}
  .section-head button{width:100%}
  .filter-row{align-items:stretch;flex-direction:column}
}
</style>
