<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useAuthStore } from '../../stores/auth'
import { savedTime } from '../../components/savedTime'
import {
  categoryLabel,
  listPublishedAnnouncements,
  type PublishedAnnouncement,
} from '../../api/announcements'

const auth = useAuthStore()
const items = ref<PublishedAnnouncement[]>([])
let generation = 0

const latest = computed(() => items.value[0] || null)

async function load(userId: string | undefined) {
  const turn = ++generation
  items.value = []
  if (!userId) return
  try {
    const res = await listPublishedAnnouncements()
    if (turn !== generation) return
    items.value = res.items || []
  } catch {
    if (turn === generation) items.value = []
  }
}

watch(
  () => auth.profile?.userId,
  (userId) => {
    void load(userId)
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  generation++
})
</script>

<template>
  <section
    v-if="latest"
    class="announcement-bar"
    aria-label="系统公告摘要"
    data-test="messages-announcement-bar"
  >
    <div class="bar-main">
      <span class="bar-tag">系统公告</span>
      <span class="bar-category">{{ latest.pinned ? '置顶 · ' : '' }}{{ categoryLabel(latest.category) }}</span>
      <strong class="bar-title">{{ latest.title }}</strong>
      <span class="bar-meta">{{ savedTime(latest.publishedAt) }}</span>
    </div>
    <div class="bar-side">
      <span v-if="items.length > 1" class="bar-count">共 {{ items.length }} 条</span>
      <router-link to="/announcements" class="bar-link">查看全部 →</router-link>
    </div>
  </section>
</template>

<style scoped>
.announcement-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  margin: 14px 0 6px;
  padding: 10px 14px;
  border: 1px solid var(--border);
  border-inline-start: 3px solid var(--accent);
  border-radius: 10px;
  background: var(--canvas);
  min-width: 0;
}

.bar-main {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  min-width: 0;
  flex: 1 1 320px;
}

.bar-tag {
  font-size: 12px;
  font-weight: 700;
  color: var(--ink);
  white-space: nowrap;
}

.bar-category {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  background: color-mix(in srgb, var(--accent) 12%, transparent);
  color: var(--accent);
  white-space: nowrap;
}

.bar-title {
  font-size: 13.5px;
  color: var(--ink);
  overflow-wrap: anywhere;
}

.bar-meta,
.bar-count {
  font-size: 12px;
  color: var(--muted);
  white-space: nowrap;
}

.bar-side {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
}

.bar-link {
  font-size: 13px;
  font-weight: 600;
  color: var(--accent);
  text-decoration: none;
  white-space: nowrap;
}

.bar-link:hover {
  text-decoration: underline;
}
</style>
