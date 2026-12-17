<script setup lang="ts">
import {onUnmounted, ref, watch} from 'vue'
import {categoryLabel, listPublishedAnnouncements, type PublishedAnnouncement} from '../../api/announcements'
import {useAuthStore} from '../../stores/auth'
import {describeAnnouncementError, formatAnnouncementTime} from './announcementView'

const auth = useAuthStore()
const items = ref<PublishedAnnouncement[]>([])
const loading = ref(false)
const error = ref('')
let generation = 0

async function loadList() {
  if (loading.value || !auth.profile) return
  const current = generation
  loading.value = true
  error.value = ''
  try {
    const data = await listPublishedAnnouncements()
    if (current !== generation) return
    items.value = data.items
  } catch (reason) {
    if (current !== generation) return
    error.value = describeAnnouncementError(reason)
  } finally {
    if (current === generation) loading.value = false
  }
}

watch(() => auth.profile?.userId, userId => {
  generation++
  items.value = []
  loading.value = false
  error.value = ''
  if (userId) void loadList()
}, {immediate: true})

onUnmounted(() => { generation++ })
</script>

<template>
  <main class="announcements-page" data-test="announcements-page">
    <header class="announcements-head">
      <p class="eyebrow">站内公告</p>
      <h1>系统公告</h1>
      <p class="lead">查看系统通知、维护安排与功能更新。这里只显示管理员已发布的公告，草稿与已下线公告不会出现。</p>
      <p class="hint">置顶公告优先展示，其余按发布时间倒序，最多显示 50 条。</p>
    </header>

    <section class="card" aria-labelledby="announcements-list-heading" :aria-busy="loading">
      <div class="section-head">
        <h2 id="announcements-list-heading">已发布公告</h2>
        <button type="button" data-test="announcements-refresh" :disabled="loading || !auth.profile" @click="loadList">刷新公告</button>
      </div>
      <p v-if="!auth.profile" class="empty" data-test="announcements-login">请先登录后查看公告。</p>
      <template v-else>
        <p v-if="loading" class="list-loading" role="status" data-test="announcements-loading">正在加载公告…</p>
        <div v-else-if="error" class="list-error" role="alert" data-test="announcements-error">
          <p>{{ error }}</p>
          <button type="button" data-test="announcements-retry" @click="loadList">重新加载</button>
        </div>
        <p v-else-if="!items.length" class="empty" data-test="announcements-empty">暂无已发布公告。</p>
        <ul v-else class="announcement-list" aria-label="已发布公告列表" data-test="announcements-list">
          <li v-for="item in items" :key="item.announcementId" class="announcement-item" data-test="announcement-item"
              :data-announcement-id="item.announcementId" :data-pinned="item.pinned ? 'true' : 'false'">
            <article>
              <header class="announcement-head">
                <h3 data-test="announcement-title">{{ item.title }}</h3>
                <p class="announcement-meta">
                  <span v-if="item.pinned" class="badge pinned" data-test="announcement-pinned">置顶</span>
                  <span class="badge" data-test="announcement-category">{{ categoryLabel(item.category) }}</span>
                  <span data-test="announcement-published-at">发布于 {{ formatAnnouncementTime(item.publishedAt) }}</span>
                </p>
              </header>
              <p class="announcement-body" data-test="announcement-body">{{ item.body }}</p>
            </article>
          </li>
        </ul>
      </template>
    </section>
  </main>
</template>

<style scoped>
.announcements-page{max-width:960px;margin:auto;padding:clamp(16px,4vw,32px)}
.announcements-head{margin-bottom:8px}
.eyebrow{font-size:13px;font-weight:600;color:var(--accent);margin:0}
h1{font-size:clamp(24px,4vw,30px);line-height:1.3;margin:4px 0 10px}
.lead{font-size:14px;color:var(--muted);line-height:1.7;margin:0 0 8px;overflow-wrap:anywhere}
.hint{color:var(--muted);font-size:13px;line-height:1.6;margin:8px 0 0;overflow-wrap:anywhere}
.card{min-width:0;margin-block:12px;padding:16px;border:1px solid var(--border);border-radius:8px;background:var(--surface);overflow-wrap:anywhere}
h2{font-size:19px;margin:0 0 10px}
.section-head{display:flex;flex-wrap:wrap;gap:8px 12px;align-items:center;justify-content:space-between}
.section-head h2{margin:0}
button{font:inherit;min-height:44px;padding:6px 12px;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink);cursor:pointer}
button:disabled{cursor:not-allowed;opacity:.6}
button:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
.empty{color:var(--muted);margin:10px 0 0}
.list-loading{color:var(--muted);margin:10px 0 0}
.list-error{margin:10px 0 0}
.list-error p{margin:0 0 8px}
.error{color:light-dark(#9b351c,#ffabab);margin:8px 0 0;overflow-wrap:anywhere}
.announcement-list{list-style:none;margin:12px 0 0;padding:0;display:grid;gap:12px}
.announcement-item{min-width:0;padding:14px;border:1px solid var(--border);border-radius:8px;background:var(--canvas)}
.announcement-item[data-pinned="true"]{border-color:var(--accent);box-shadow:0 0 0 1px var(--accent) inset}
.announcement-head{display:grid;gap:6px;margin-bottom:8px}
h3{font-size:17px;line-height:1.5;margin:0;overflow-wrap:anywhere}
.announcement-meta{display:flex;flex-wrap:wrap;gap:4px 10px;align-items:center;margin:0;color:var(--muted);font-size:13px;overflow-wrap:anywhere}
.badge{display:inline-flex;align-items:center;min-height:24px;padding:0 8px;border:1px solid var(--border);border-radius:999px;font-size:12px;line-height:1.4;color:var(--ink);background:var(--surface)}
.badge.pinned{border-color:var(--accent);color:var(--accent);font-weight:600}
.announcement-body{margin:0;font-size:14px;line-height:1.75;color:var(--ink);white-space:pre-wrap;overflow-wrap:anywhere}
@media(max-width:620px){
  .announcements-page{padding:18px 14px 56px}
  .section-head{align-items:stretch;flex-direction:column}
  .section-head button{width:100%}
  .announcement-item{padding:12px}
}
</style>
