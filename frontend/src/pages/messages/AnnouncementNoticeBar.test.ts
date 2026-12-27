import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { beforeEach, expect, it, vi } from 'vitest'
import AnnouncementNoticeBar from './AnnouncementNoticeBar.vue'
import { useAuthStore } from '../../stores/auth'
import * as api from '../../api/announcements'

vi.mock('../../api/announcements', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../api/announcements')>()
  return { ...actual, listPublishedAnnouncements: vi.fn() }
})

function mountBar() {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().profile = { userId: 'u1' } as never
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/messages', component: { template: '<div/>' } },
      { path: '/announcements', component: { template: '<div/>' } },
    ],
  })
  return mount(AnnouncementNoticeBar, { global: { plugins: [pinia, router] } })
}

beforeEach(() => {
  vi.resetAllMocks()
})

it('shows latest published announcement summary and link to /announcements', async () => {
  vi.mocked(api.listPublishedAnnouncements).mockResolvedValue({
    items: [
      {
        announcementId: 'a1',
        title: '系统更新与数据口径说明',
        body: '内容',
        category: 'UPDATE',
        pinned: true,
        publishedAt: '2026-12-22T07:50:00Z',
        createdAt: '2026-12-22T07:50:00Z',
        updatedAt: '2026-12-22T07:50:00Z',
      },
      {
        announcementId: 'a2',
        title: '历史公告',
        body: '内容',
        category: 'NOTICE',
        pinned: false,
        publishedAt: '2026-12-21T07:50:00Z',
        createdAt: '2026-12-21T07:50:00Z',
        updatedAt: '2026-12-21T07:50:00Z',
      },
    ],
  })
  const w = mountBar()
  try {
    await flushPromises()
    const bar = w.get('[data-test="messages-announcement-bar"]')
    expect(bar.text()).toContain('系统公告')
    expect(bar.text()).toContain('置顶 · 更新')
    expect(bar.text()).toContain('系统更新与数据口径说明')
    expect(bar.text()).toContain('共 2 条')
    expect(bar.get('a').attributes('href')).toBe('/announcements')
  } finally {
    w.unmount()
  }
})

it('renders nothing when empty or when loading fails', async () => {
  vi.mocked(api.listPublishedAnnouncements).mockResolvedValueOnce({ items: [] })
  const w1 = mountBar()
  await flushPromises()
  expect(w1.find('[data-test="messages-announcement-bar"]').exists()).toBe(false)
  w1.unmount()

  vi.mocked(api.listPublishedAnnouncements).mockRejectedValueOnce(new Error('offline'))
  const w2 = mountBar()
  await flushPromises()
  expect(w2.find('[data-test="messages-announcement-bar"]').exists()).toBe(false)
  w2.unmount()
})
