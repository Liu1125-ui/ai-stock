<script setup lang="ts">
import {computed, onUnmounted, ref, watch} from 'vue'
import {ApiError} from '../../../api/auth'
import {
  actionLabel, actOnAnnouncement, ANNOUNCEMENT_CATEGORY_OPTIONS, ANNOUNCEMENT_STATUS_OPTIONS, categoryLabel,
  createAnnouncement, getAdminAnnouncement, listAdminAnnouncements, newAnnouncementRequestId, statusLabel,
  updateAnnouncement, type Announcement, type AnnouncementCategory, type AnnouncementDetail, type AnnouncementStatus,
  type AnnouncementTransitionAction,
} from '../../../api/announcements'
import {useAuthStore} from '../../../stores/auth'
import {
  clearPendingRequest, codePointLength, describeAnnouncementError, formFingerprint, formatAnnouncementTime,
  isDefinitiveFailure, pendingKey, reserveAnnouncementRequestId, validateAnnouncementForm, type PendingRequest,
} from '../../announcements/announcementView'

const auth = useAuthStore()
const statusFilter = ref<AnnouncementStatus | ''>('')
const announcements = ref<Announcement[]>([])
const detail = ref<AnnouncementDetail | null>(null)
const listLoading = ref(false)
const listError = ref('')
const detailLoading = ref(false)
const detailError = ref('')
const creating = ref(false)
const saving = ref(false)
const actionBusy = ref<AnnouncementTransitionAction | null>(null)
const apiForbidden = ref(false)
const createForm = ref<{title: string;body: string;category: AnnouncementCategory;pinned: boolean}>({title: '', body: '', category: 'NOTICE', pinned: false})
const createErrors = ref<string[]>([])
const createError = ref('')
const createNotice = ref('')
const editForm = ref<{title: string;body: string;category: AnnouncementCategory;pinned: boolean}>({title: '', body: '', category: 'NOTICE', pinned: false})
const editing = ref(false)
const editErrors = ref<string[]>([])
const editError = ref('')
const actionError = ref('')
const actionNotice = ref('')
const pending = ref<Record<string, PendingRequest>>({})
let generation = 0
let listGeneration = 0

const isAdmin = computed(() => auth.profile?.role === 'ADMIN')
const blocked = computed(() => (!!auth.profile && !isAdmin.value) || apiForbidden.value)
const selectedId = computed(() => detail.value?.announcement.announcementId ?? '')
const selectedStatus = computed(() => detail.value?.announcement.status ?? '')
const canPublish = computed(() => selectedStatus.value === 'DRAFT' || selectedStatus.value === 'OFFLINE')
const canOffline = computed(() => selectedStatus.value === 'PUBLISHED')
const createTitleCount = computed(() => codePointLength(createForm.value.title))
const createBodyCount = computed(() => codePointLength(createForm.value.body))
const editTitleCount = computed(() => codePointLength(editForm.value.title))
const editBodyCount = computed(() => codePointLength(editForm.value.body))

function fillEditForm(announcement: Announcement) {
  editForm.value = {title: announcement.title, body: announcement.body, category: announcement.category, pinned: announcement.pinned}
}

function resetState() {
  announcements.value = []
  detail.value = null
  listLoading.value = false
  listError.value = ''
  detailLoading.value = false
  detailError.value = ''
  creating.value = false
  saving.value = false
  actionBusy.value = null
  createForm.value = {title: '', body: '', category: 'NOTICE', pinned: false}
  createErrors.value = []
  createError.value = ''
  createNotice.value = ''
  editForm.value = {title: '', body: '', category: 'NOTICE', pinned: false}
  editing.value = false
  editErrors.value = []
  editError.value = ''
  actionError.value = ''
  actionNotice.value = ''
  pending.value = {}
}

async function loadList() {
  if (blocked.value) return
  const current = generation
  const token = ++listGeneration
  listLoading.value = true
  listError.value = ''
  try {
    const data = await listAdminAnnouncements(statusFilter.value)
    if (current !== generation || token !== listGeneration) return
    announcements.value = data.items
    apiForbidden.value = false
  } catch (reason) {
    if (current !== generation || token !== listGeneration) return
    if (reason instanceof ApiError && reason.status === 403) {
      apiForbidden.value = true
      announcements.value = []
    } else {
      listError.value = describeAnnouncementError(reason, 'admin')
    }
  } finally {
    if (current === generation && token === listGeneration) listLoading.value = false
  }
}

function changeFilter() {
  if (blocked.value) return
  detail.value = null
  editing.value = false
  editErrors.value = []
  editError.value = ''
  detailError.value = ''
  actionError.value = ''
  actionNotice.value = ''
  createError.value = ''
  createNotice.value = ''
  void loadList()
}

async function openDetail(announcementId: string) {
  if (detailLoading.value || blocked.value) return
  const current = generation
  detailLoading.value = true
  detailError.value = ''
  actionError.value = ''
  actionNotice.value = ''
  editing.value = false
  editErrors.value = []
  editError.value = ''
  createError.value = ''
  createNotice.value = ''
  try {
    const data = await getAdminAnnouncement(announcementId)
    if (current !== generation) return
    detail.value = data
    fillEditForm(data.announcement)
  } catch (reason) {
    if (current !== generation) return
    if (reason instanceof ApiError && reason.status === 403) {
      apiForbidden.value = true
      detail.value = null
    } else {
      detailError.value = describeAnnouncementError(reason, 'admin')
      if (reason instanceof ApiError && [401, 404].includes(reason.status)) detail.value = null
      if (reason instanceof ApiError && reason.status === 404) await loadList()
    }
  } finally {
    if (current === generation) detailLoading.value = false
  }
}

async function refreshAfterChange(announcementId: string, message: string) {
  const current = generation
  const latest = await getAdminAnnouncement(announcementId).catch(() => null)
  if (current !== generation) return
  if (latest) {
    detail.value = latest
    fillEditForm(latest.announcement)
  }
  editing.value = false
  editErrors.value = []
  editError.value = ''
  actionNotice.value = ''
  actionError.value = message
  await loadList()
}

async function submitCreate() {
  if (creating.value || blocked.value) return
  const title = createForm.value.title.trim()
  const body = createForm.value.body.trim()
  const category = createForm.value.category
  const pinned = createForm.value.pinned
  createErrors.value = validateAnnouncementForm({title, body, category, pinned})
  createError.value = ''
  createNotice.value = ''
  if (createErrors.value.length) return
  const key = pendingKey('create')
  const reserved = reserveAnnouncementRequestId(pending.value, key, formFingerprint({title, body, category, pinned}), newAnnouncementRequestId)
  pending.value = reserved.pending
  const requestId = reserved.requestId
  const current = generation
  creating.value = true
  try {
    const created = await createAnnouncement({requestId, title, body, category, pinned})
    if (current !== generation) return
    pending.value = clearPendingRequest(pending.value, key, requestId)
    createErrors.value = []
    createForm.value = {title: '', body: '', category: 'NOTICE', pinned: false}
    detail.value = created
    fillEditForm(created.announcement)
    editing.value = false
    editErrors.value = []
    editError.value = ''
    detailError.value = ''
    actionError.value = ''
    actionNotice.value = ''
    createNotice.value = '公告已创建（草稿）。发布后用户公告页可见。'
    await loadList()
  } catch (reason) {
    if (current !== generation) return
    const definitive = isDefinitiveFailure(reason)
    if (definitive) pending.value = clearPendingRequest(pending.value, key, requestId)
    createError.value = describeAnnouncementError(reason, 'admin') + (definitive ? '' : ' 内容不变再次提交将沿用原请求编号。')
    if (reason instanceof ApiError && reason.status === 403) {
      apiForbidden.value = true
      detail.value = null
    } else if (reason instanceof ApiError && reason.code === 'ANNOUNCEMENT_REQUEST_CONFLICT') {
      await loadList()
    }
  } finally {
    if (current === generation) creating.value = false
  }
}

function openEdit() {
  if (!detail.value || blocked.value || saving.value || actionBusy.value !== null) return
  editing.value = true
  editErrors.value = []
  editError.value = ''
  actionError.value = ''
  actionNotice.value = ''
  fillEditForm(detail.value.announcement)
}

function cancelEdit() {
  editing.value = false
  editErrors.value = []
  editError.value = ''
  if (detail.value) fillEditForm(detail.value.announcement)
}

async function submitEdit() {
  if (saving.value || !detail.value || blocked.value) return
  const target = detail.value.announcement
  const title = editForm.value.title.trim()
  const body = editForm.value.body.trim()
  const category = editForm.value.category
  const pinned = editForm.value.pinned
  editErrors.value = validateAnnouncementForm({title, body, category, pinned})
  editError.value = ''
  actionError.value = ''
  actionNotice.value = ''
  if (editErrors.value.length) return
  const key = pendingKey('update', target.announcementId)
  const reserved = reserveAnnouncementRequestId(pending.value, key,
    formFingerprint({title, body, category, pinned, expectedRevision: target.revision}), newAnnouncementRequestId)
  pending.value = reserved.pending
  const requestId = reserved.requestId
  const current = generation
  saving.value = true
  try {
    const data = await updateAnnouncement(target.announcementId, {requestId, title, body, category, pinned, expectedRevision: target.revision})
    if (current !== generation) return
    pending.value = clearPendingRequest(pending.value, key, requestId)
    detail.value = data
    fillEditForm(data.announcement)
    editing.value = false
    editErrors.value = []
    editError.value = ''
    actionNotice.value = '公告修改已保存。'
    await loadList()
  } catch (reason) {
    if (current !== generation) return
    const definitive = isDefinitiveFailure(reason)
    if (definitive) pending.value = clearPendingRequest(pending.value, key, requestId)
    if (reason instanceof ApiError && reason.status === 403) {
      apiForbidden.value = true
      detail.value = null
      return
    }
    if (reason instanceof ApiError && reason.code === 'ANNOUNCEMENT_REVISION_CONFLICT') {
      await refreshAfterChange(target.announcementId, '公告已被更新，已刷新最新状态，请确认后重试。')
      return
    }
    if (reason instanceof ApiError && reason.code === 'ANNOUNCEMENT_STATUS_INVALID') {
      await refreshAfterChange(target.announcementId, '当前公告状态不支持该操作，已刷新最新状态。')
      return
    }
    if (reason instanceof ApiError && reason.code === 'ANNOUNCEMENT_REQUEST_CONFLICT') {
      await refreshAfterChange(target.announcementId, '请求编号已用于其他公告操作，请重新提交。')
      return
    }
    if (reason instanceof ApiError && reason.status === 404) {
      detail.value = null
      editing.value = false
      actionError.value = '该公告不存在或已被移除。'
      await loadList()
      return
    }
    editError.value = describeAnnouncementError(reason, 'admin') + (definitive ? '' : ' 内容不变再次提交将沿用原请求编号。')
  } finally {
    if (current === generation) saving.value = false
  }
}

async function submitAction(action: AnnouncementTransitionAction) {
  if (actionBusy.value !== null || !detail.value || blocked.value) return
  const target = detail.value.announcement
  actionError.value = ''
  actionNotice.value = ''
  editError.value = ''
  const key = pendingKey('action', target.announcementId, action)
  const reserved = reserveAnnouncementRequestId(pending.value, key,
    JSON.stringify({action, expectedRevision: target.revision}), newAnnouncementRequestId)
  pending.value = reserved.pending
  const requestId = reserved.requestId
  const current = generation
  actionBusy.value = action
  try {
    const data = await actOnAnnouncement(target.announcementId, {requestId, action, expectedRevision: target.revision})
    if (current !== generation) return
    pending.value = clearPendingRequest(pending.value, key, requestId)
    detail.value = data
    fillEditForm(data.announcement)
    editing.value = false
    editErrors.value = []
    editError.value = ''
    actionNotice.value = action === 'PUBLISH' ? '公告已发布，用户公告页可见。' : '公告已下线，用户公告页不再可见。'
    await loadList()
  } catch (reason) {
    if (current !== generation) return
    const definitive = isDefinitiveFailure(reason)
    if (definitive) pending.value = clearPendingRequest(pending.value, key, requestId)
    if (reason instanceof ApiError && reason.status === 403) {
      apiForbidden.value = true
      detail.value = null
      return
    }
    if (reason instanceof ApiError && reason.code === 'ANNOUNCEMENT_REVISION_CONFLICT') {
      await refreshAfterChange(target.announcementId, '公告已被更新，已刷新最新状态，请确认后重试。')
      return
    }
    if (reason instanceof ApiError && reason.code === 'ANNOUNCEMENT_STATUS_INVALID') {
      await refreshAfterChange(target.announcementId, '当前公告状态不支持该操作，已刷新最新状态。')
      return
    }
    if (reason instanceof ApiError && reason.code === 'ANNOUNCEMENT_REQUEST_CONFLICT') {
      await refreshAfterChange(target.announcementId, '请求编号已用于其他公告操作，请重新提交。')
      return
    }
    if (reason instanceof ApiError && reason.status === 404) {
      detail.value = null
      actionError.value = '该公告不存在或已被移除。'
      await loadList()
      return
    }
    actionError.value = describeAnnouncementError(reason, 'admin') + (definitive ? '' : ' 内容不变再次提交将沿用原请求编号。')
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
  <main class="admin-announcements-page" data-test="admin-announcements-page">
    <header class="admin-announcements-head">
      <p class="eyebrow">管理员工作区</p>
      <h1>公告管理</h1>
      <p class="lead">创建、编辑、发布与下线站内公告，并查看可追踪的操作历史。草稿与已下线公告不会出现在用户公告页；公告不提供物理删除，下线即可停止展示并保留历史。</p>
      <p class="hint">操作历史记录操作者、动作、前后状态、追踪编号（trace）与时间；创建/编辑/发布/下线同时写入操作审计，可按追踪或请求编号在操作审计页查询。</p>
    </header>

    <p v-if="blocked" class="error permission-error" role="alert" data-test="admin-announcements-denied">仅管理员可以访问公告管理。</p>
    <p v-else-if="!auth.profile" class="empty" data-test="admin-announcements-login">请先登录后使用公告管理。</p>
    <template v-else>
      <section class="card" aria-labelledby="admin-announcements-list-heading" :aria-busy="listLoading">
        <div class="section-head">
          <h2 id="admin-announcements-list-heading">公告列表</h2>
          <button type="button" data-test="admin-announcements-refresh" :disabled="listLoading" @click="loadList">刷新列表</button>
        </div>
        <div class="filter-row">
          <label for="admin-announcements-status">状态筛选</label>
          <select id="admin-announcements-status" data-test="admin-announcements-status-filter" v-model="statusFilter" :disabled="listLoading" @change="changeFilter">
            <option value="">全部状态</option>
            <option v-for="option in ANNOUNCEMENT_STATUS_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
          </select>
        </div>
        <p v-if="listLoading" class="list-loading" role="status" data-test="admin-announcements-loading">正在加载公告列表…</p>
        <div v-else-if="listError" class="list-error" role="alert" data-test="admin-announcements-error">
          <p>{{ listError }}</p>
          <button type="button" data-test="admin-announcements-retry" @click="loadList">重新加载</button>
        </div>
        <p v-else-if="!announcements.length" class="empty" data-test="admin-announcements-empty">当前筛选条件下暂无公告。</p>
        <ul v-else class="announcement-list" aria-label="全部公告列表" data-test="admin-announcements-list">
          <li v-for="item in announcements" :key="item.announcementId" class="announcement-item" :class="{selected: selectedId === item.announcementId}">
            <button type="button" class="announcement-open" data-test="admin-announcement-item" :data-announcement-id="item.announcementId"
                    :aria-current="selectedId === item.announcementId ? 'true' : undefined" @click="openDetail(item.announcementId)">
              <span class="announcement-title">{{ item.title }}</span>
              <span class="announcement-meta">
                <span v-if="item.pinned" class="pinned-tag">置顶</span>
                <span>{{ categoryLabel(item.category) }}</span>
                <span class="status">{{ statusLabel(item.status) }}</span>
                <span>版本 {{ item.revision }}</span>
                <span>更新于 {{ formatAnnouncementTime(item.updatedAt) }}</span>
              </span>
            </button>
          </li>
        </ul>
      </section>

      <section class="card" aria-labelledby="announcement-create-heading">
        <h2 id="announcement-create-heading">创建公告</h2>
        <form class="create-form" data-test="announcement-create-form" novalidate @submit.prevent="submitCreate">
          <div class="field">
            <label for="announcement-create-title">标题</label>
            <input id="announcement-create-title" data-test="announcement-create-title" v-model="createForm.title" type="text" autocomplete="off" placeholder="用一句话概括公告主题（1–120 字）">
            <span class="counter">{{ createTitleCount }} / 120</span>
          </div>
          <div class="field">
            <label for="announcement-create-category">分类</label>
            <select id="announcement-create-category" data-test="announcement-create-category" v-model="createForm.category">
              <option v-for="option in ANNOUNCEMENT_CATEGORY_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
            </select>
          </div>
          <div class="field checkbox-field">
            <label for="announcement-create-pinned"><input id="announcement-create-pinned" data-test="announcement-create-pinned" v-model="createForm.pinned" type="checkbox"> 置顶展示</label>
          </div>
          <div class="field">
            <label for="announcement-create-body">正文</label>
            <textarea id="announcement-create-body" data-test="announcement-create-body" v-model="createForm.body" rows="5" placeholder="公告正文（1–4000 字，可含换行）"></textarea>
            <span class="counter">{{ createBodyCount }} / 4000</span>
          </div>
          <div class="action-row">
            <button type="submit" data-test="announcement-create-submit" :disabled="creating">{{ creating ? '正在创建…' : '创建草稿' }}</button>
          </div>
        </form>
        <ul v-if="createErrors.length" class="errors" role="alert" data-test="announcement-create-errors">
          <li v-for="problem in createErrors" :key="problem">{{ problem }}</li>
        </ul>
        <p v-if="createError" class="error create-error" role="alert" data-test="announcement-create-error">{{ createError }}</p>
        <p v-if="createNotice" class="notice create-notice" role="status" data-test="announcement-create-notice">{{ createNotice }}</p>
        <p class="hint">创建后为草稿，不会出现在用户公告页；发布后才对用户可见。结果不明（网络中断/5xx）时内容不变再次提交会沿用原请求编号，避免重复创建。</p>
      </section>

      <section class="card announcement-detail" aria-labelledby="announcement-detail-heading" :aria-busy="detailLoading">
        <h2 id="announcement-detail-heading">公告详情与操作</h2>
        <p v-if="detailLoading" class="detail-loading" role="status" data-test="announcement-detail-loading">正在加载公告详情…</p>
        <p v-if="detailError" class="error detail-error" role="alert" data-test="announcement-detail-error">{{ detailError }}</p>
        <p v-if="actionNotice" class="notice action-notice" role="status" data-test="announcement-action-notice">{{ actionNotice }}</p>
        <p v-if="actionError" class="error action-error" role="alert" data-test="announcement-action-error">{{ actionError }}</p>
        <p v-if="!detail && !detailLoading && !detailError && !actionError" class="empty" data-test="announcement-detail-empty">从上方列表选择一条公告查看详情、操作历史并编辑/发布/下线，或在上方创建新公告。</p>
        <template v-if="detail">
          <header class="detail-head">
            <h3 data-test="announcement-detail-title">{{ detail.announcement.title }}</h3>
            <p class="announcement-meta" data-test="announcement-detail-meta">
              <span v-if="detail.announcement.pinned" class="pinned-tag" data-test="announcement-detail-pinned">置顶</span>
              <span data-test="announcement-detail-category">{{ categoryLabel(detail.announcement.category) }}</span>
              <span class="status" data-test="announcement-detail-status">{{ statusLabel(detail.announcement.status) }}</span>
              <span data-test="announcement-detail-revision">版本 {{ detail.announcement.revision }}</span>
              <span>创建于 {{ formatAnnouncementTime(detail.announcement.createdAt) }}</span>
              <span>更新于 {{ formatAnnouncementTime(detail.announcement.updatedAt) }}</span>
              <span v-if="detail.announcement.publishedAt" data-test="announcement-detail-published-at">发布于 {{ formatAnnouncementTime(detail.announcement.publishedAt) }}</span>
            </p>
            <p class="announcement-meta detail-ids">
              <span :title="detail.announcement.createdBy">创建者：{{ auth.profile?.userId === detail.announcement.createdBy ? auth.profile.nickname : detail.announcement.createdBy.slice(0, 8) }}</span>
              <span :title="detail.announcement.updatedBy">最近操作者：{{ auth.profile?.userId === detail.announcement.updatedBy ? auth.profile.nickname : detail.announcement.updatedBy.slice(0, 8) }}</span>
            </p>
          </header>
 <p class="announcement-body" data-test="announcement-detail-body">{{ detail.announcement.body }}</p>
 <p class="hint small"><a :href="'/admin/audits?targetId=' + encodeURIComponent(detail.announcement.announcementId)" data-test="announcement-audit-link">查看本公告操作审计</a>（按公告编号过滤用户审计）</p>

          <div class="action-panel">
            <div class="action-row">
              <button v-if="canPublish" type="button" data-test="announcement-publish" data-action="PUBLISH" :disabled="actionBusy !== null || saving || creating" @click="submitAction('PUBLISH')">{{ actionBusy === 'PUBLISH' ? '正在发布…' : (detail.announcement.status === 'OFFLINE' ? '重新发布' : '发布公告') }}</button>
              <button v-if="canOffline" type="button" data-test="announcement-offline" data-action="OFFLINE" :disabled="actionBusy !== null || saving || creating" @click="submitAction('OFFLINE')">{{ actionBusy === 'OFFLINE' ? '正在下线…' : '下线公告' }}</button>
              <button v-if="!editing" type="button" data-test="announcement-edit-open" :disabled="actionBusy !== null || saving" @click="openEdit">编辑公告</button>
            </div>
            <p class="hint">发布后用户公告页可见；下线后用户不可见，但管理员仍可查看操作历史并重新发布；不提供物理删除。</p>
          </div>

          <form v-if="editing" class="edit-form" data-test="announcement-edit-form" novalidate @submit.prevent="submitEdit">
            <div class="field">
              <label for="announcement-edit-title">标题</label>
              <input id="announcement-edit-title" data-test="announcement-edit-title" v-model="editForm.title" type="text" autocomplete="off">
              <span class="counter">{{ editTitleCount }} / 120</span>
            </div>
            <div class="field">
              <label for="announcement-edit-category">分类</label>
              <select id="announcement-edit-category" data-test="announcement-edit-category" v-model="editForm.category">
                <option v-for="option in ANNOUNCEMENT_CATEGORY_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
              </select>
            </div>
            <div class="field checkbox-field">
              <label for="announcement-edit-pinned"><input id="announcement-edit-pinned" data-test="announcement-edit-pinned" v-model="editForm.pinned" type="checkbox"> 置顶展示</label>
            </div>
            <div class="field">
              <label for="announcement-edit-body">正文</label>
              <textarea id="announcement-edit-body" data-test="announcement-edit-body" v-model="editForm.body" rows="5"></textarea>
              <span class="counter">{{ editBodyCount }} / 4000</span>
            </div>
            <div class="action-row">
              <button type="submit" data-test="announcement-edit-submit" :disabled="saving || actionBusy !== null">{{ saving ? '正在保存…' : '保存修改' }}</button>
              <button type="button" data-test="announcement-edit-cancel" :disabled="saving" @click="cancelEdit">取消编辑</button>
            </div>
          </form>
          <ul v-if="editing && editErrors.length" class="errors" role="alert" data-test="announcement-edit-errors">
            <li v-for="problem in editErrors" :key="problem">{{ problem }}</li>
          </ul>
          <p v-if="editing && editError" class="error edit-error" role="alert" data-test="announcement-edit-error">{{ editError }}</p>

          <section class="history" aria-labelledby="announcement-history-heading">
            <h3 id="announcement-history-heading">操作历史</h3>
            <p v-if="!detail.actions.length" class="empty" data-test="announcement-history-empty">暂无操作记录。</p>
            <ol v-else class="history-list" data-test="announcement-history">
              <li v-for="entry in detail.actions" :key="entry.actionId" class="history-item" data-test="announcement-history-item">
                <p class="history-main">
                  <span class="history-action" data-test="announcement-history-action">{{ actionLabel(entry.action) }}</span>
                  <span data-test="announcement-history-route">{{ entry.fromStatus ? statusLabel(entry.fromStatus) : '—' }} → {{ statusLabel(entry.toStatus) }}</span>
                  <span data-test="announcement-history-time">{{ formatAnnouncementTime(entry.createdAt) }}</span>
                </p>
                <p class="history-meta">
                  <span data-test="announcement-history-actor" :title="entry.actorId">操作者：{{ auth.profile?.userId === entry.actorId ? auth.profile.nickname : entry.actorId.slice(0, 8) }}</span>
                  <span data-test="announcement-history-trace">追踪编号：{{ entry.traceId }}</span>
                  <span data-test="announcement-history-request">请求编号：{{ entry.requestId }}</span>
                </p>
              </li>
            </ol>
            <p class="hint">操作者、动作、前后状态、追踪编号与时间来自服务端操作历史；创建/编辑/发布/下线同时写入操作审计。</p>
          </section>
        </template>
      </section>
    </template>
  </main>
</template>

<style scoped>
.admin-announcements-page{max-width:960px;margin:auto;padding:clamp(16px,4vw,32px)}
.admin-announcements-head{margin-bottom:8px}
.eyebrow{font-size:13px;font-weight:600;color:var(--accent);margin:0}
h1{font-size:clamp(24px,4vw,30px);line-height:1.3;margin:4px 0 10px}
.lead{font-size:14px;color:var(--muted);line-height:1.7;margin:0 0 8px;overflow-wrap:anywhere}
.hint{color:var(--muted);font-size:13px;line-height:1.6;margin:8px 0 0;overflow-wrap:anywhere}
.card{min-width:0;margin-block:12px;padding:16px;border:1px solid var(--border);border-radius:8px;background:var(--surface);overflow-wrap:anywhere}
h2{font-size:19px;margin:0 0 10px}
h3{font-size:17px;line-height:1.5;margin:0 0 6px;overflow-wrap:anywhere}
.section-head{display:flex;flex-wrap:wrap;gap:8px 12px;align-items:center;justify-content:space-between}
.section-head h2{margin:0}
.filter-row{display:flex;flex-wrap:wrap;gap:8px;align-items:center;margin:10px 0 0}
.filter-row label{font-weight:600}
.filter-row select{flex:1 1 180px;min-width:0}
.create-form,.edit-form{display:grid;gap:10px;margin-top:10px}
.field{display:flex;flex-direction:column;gap:4px;min-width:0}
.field label{font-weight:600}
.checkbox-field label{display:flex;align-items:center;gap:8px;min-height:44px;font-weight:600;cursor:pointer}
.checkbox-field input{width:20px;height:20px;min-height:0;padding:0;flex:none}
input,select,textarea,button{font:inherit}
input[type="text"],select,textarea{width:100%;min-height:44px;padding:8px 10px;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink);box-sizing:border-box}
textarea{resize:vertical;min-height:96px;line-height:1.6}
button{min-height:44px;padding:6px 12px;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink);cursor:pointer}
button:disabled{cursor:not-allowed;opacity:.6}
input:focus-visible,select:focus-visible,textarea:focus-visible,button:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
.counter{color:var(--muted);font-size:12px;text-align:right}
.action-row{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.errors{margin:10px 0 0;padding-left:20px}
.error{color:light-dark(#9b351c,#ffabab);margin:8px 0 0;overflow-wrap:anywhere}
.notice{color:light-dark(#1f5c33,#9fe0b0);margin:8px 0 0;overflow-wrap:anywhere}
.empty{color:var(--muted);margin:10px 0 0}
.list-loading{color:var(--muted);margin:10px 0 0}
.permission-error{margin-top:12px;font-weight:600}
.list-error{margin:10px 0 0}
.list-error p{margin:0 0 8px}
.announcement-list{list-style:none;margin:10px 0 0;padding:0;display:grid;gap:8px}
.announcement-item{min-width:0}
.announcement-open{display:grid;gap:4px;width:100%;text-align:left;padding:10px 12px}
.announcement-item.selected .announcement-open{border-color:var(--accent);box-shadow:0 0 0 1px var(--accent) inset}
.announcement-title{font-weight:600;overflow-wrap:anywhere}
.announcement-meta{display:flex;flex-wrap:wrap;gap:2px 10px;align-items:center;margin:0;color:var(--muted);font-size:13px;overflow-wrap:anywhere}
.announcement-meta .status{font-weight:600;color:var(--ink)}
.pinned-tag{display:inline-flex;align-items:center;min-height:24px;padding:0 8px;border:1px solid var(--accent);border-radius:999px;font-size:12px;font-weight:600;color:var(--accent);background:var(--surface)}
.detail-head{margin:0 0 10px}
.detail-ids{margin-top:4px}
.announcement-body{margin:0;font-size:14px;line-height:1.75;color:var(--ink);white-space:pre-wrap;overflow-wrap:anywhere}
.action-panel{margin-top:14px;display:grid;gap:8px;border-top:1px solid var(--border);padding-top:12px}
.edit-form{margin-top:12px;padding:12px;border:1px solid var(--border);border-radius:8px;background:var(--canvas)}
.history{margin-top:16px;border-top:1px solid var(--border);padding-top:12px}
.history-list{list-style:none;margin:8px 0 0;padding:0;display:grid;gap:8px}
.history-item{padding:10px 12px;border:1px solid var(--border);border-radius:8px;background:var(--canvas)}
.history-main{display:flex;flex-wrap:wrap;gap:4px 12px;align-items:center;margin:0;font-size:14px;overflow-wrap:anywhere}
.history-action{font-weight:600}
.history-meta{display:flex;flex-wrap:wrap;gap:2px 12px;margin:4px 0 0;color:var(--muted);font-size:12px;overflow-wrap:anywhere}
@media(max-width:620px){
  .admin-announcements-page{padding:18px 14px 56px}
  .action-row{flex-direction:column;align-items:stretch}
  .action-row button{width:100%}
  .section-head{align-items:stretch;flex-direction:column}
  .section-head button{width:100%}
  .filter-row{align-items:stretch;flex-direction:column}
}
</style>
