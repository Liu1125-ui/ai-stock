<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useAuthStore } from '../../stores/auth'
import {
  categoryLabel,
  listPublishedAnnouncements,
  type PublishedAnnouncement,
} from '../../api/announcements'

const auth = useAuthStore()
const latestPinned = ref<PublishedAnnouncement | null>(null)
const dismissedKey = ref('')
let generation = 0

function storageKey(userId: string) {
  return `aistock:dismissed-pinned-announcement:${userId}`
}

function itemKey(item: PublishedAnnouncement) {
  return `${item.announcementId}:${item.updatedAt}`
}

function readDismissed(userId: string): string {
  try {
    return localStorage.getItem(storageKey(userId)) || ''
  } catch {
    return ''
  }
}

const visibleBanner = computed(() => {
  const item = latestPinned.value
  if (!item || !auth.profile?.userId) return null
  return dismissedKey.value === itemKey(item) ? null : item
})

function dismiss() {
  const item = latestPinned.value
  const userId = auth.profile?.userId
  if (!item || !userId) return
  const key = itemKey(item)
  dismissedKey.value = key
  try {
    localStorage.setItem(storageKey(userId), key)
  } catch {}
}

async function loadPinned(userId: string | undefined) {
  const turn = ++generation
  latestPinned.value = null
  if (!userId) {
    dismissedKey.value = ''
    return
  }
  dismissedKey.value = readDismissed(userId)
  try {
    const res = await listPublishedAnnouncements()
    if (turn !== generation) return
    latestPinned.value = res.items.find((item) => item.pinned) || null
  } catch {
    if (turn === generation) latestPinned.value = null
  }
}

watch(
  () => auth.profile?.userId,
  (userId) => {
    void loadPinned(userId)
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  generation++
})
</script>

<template>
  <aside
    v-if="visibleBanner"
    class="pinned-announcement-banner"
    role="region"
    aria-label="置顶公告"
    data-test="pinned-announcement-banner"
  >
    <div class="banner-main">
      <span class="banner-badge">置顶 · {{ categoryLabel(visibleBanner.category) }}</span>
      <span class="banner-title">{{ visibleBanner.title }}</span>
    </div>
    <div class="banner-actions">
      <router-link to="/announcements" class="banner-link">查看详情 →</router-link>
      <button
        type="button"
        class="banner-close"
        aria-label="关闭置顶公告提示"
        data-test="dismiss-pinned-announcement"
        @click="dismiss"
      >
        ×
      </button>
    </div>
  </aside>
</template>

<style scoped>
.pinned-announcement-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  padding: 6px 10px 6px 12px;
  margin: 0 0 10px;
  border: 1px solid color-mix(in srgb, var(--accent) 28%, var(--border));
  border-radius: 8px;
  background: color-mix(in srgb, var(--accent) 6%, var(--surface));
  min-width: 0;
}

.banner-main {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 1 1 auto;
}

.banner-badge {
  flex: none;
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  background: color-mix(in srgb, var(--accent) 14%, transparent);
  color: var(--accent);
  white-space: nowrap;
}

.banner-title {
  min-width: 0;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.banner-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: none;
}

.banner-link {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--accent);
  text-decoration: none;
  white-space: nowrap;
}

.banner-link:hover {
  text-decoration: underline;
}

.banner-close {
  display: inline-grid;
  place-items: center;
  width: 24px;
  height: 24px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--muted);
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
}

.banner-close:hover {
  background: var(--canvas);
  color: var(--ink);
}

.banner-close:focus-visible,
.banner-link:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

@media (max-width: 640px) {
  .pinned-announcement-banner {
    flex-wrap: wrap;
    padding: 8px 10px;
  }

  .banner-title {
    white-space: normal;
  }

  .banner-actions {
    margin-left: auto;
  }
}
</style>
