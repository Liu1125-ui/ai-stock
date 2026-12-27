import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { beforeEach, expect, it, vi } from 'vitest'
import PinnedAnnouncementBanner from './PinnedAnnouncementBanner.vue'
import { useAuthStore } from '../../stores/auth'
import * as api from '../../api/announcements'

vi.mock('../../api/announcements', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../api/announcements')>()
  return { ...actual, listPublishedAnnouncements: vi.fn() }
})

const pinned = (overrides: Partial<api.PublishedAnnouncement> = {}): api.PublishedAnnouncement => ({
  announcementId: 'ann-1',
  title: '系统更新与数据口径说明',
  body: '正文',
  category: 'UPDATE',
  pinned: true,
  publishedAt: '2026-12-22T07:50:00Z',
  createdAt: '2026-12-22T07:50:00Z',
  updatedAt: '2026-12-22T07:50:00Z',
  ...overrides,
})

function mountBanner(userId = 'u1') {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().profile = userId ? ({ userId } as never) : null
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div/>' } },
      { path: '/announcements', component: { template: '<div/>' } },
    ],
  })
  return mount(PinnedAnnouncementBanner, { global: { plugins: [pinia, router] } })
}

beforeEach(() => {
  localStorage.clear()
  vi.resetAllMocks()
})

it('stays hidden when there is no pinned announcement or request fails', async () => {
  vi.mocked(api.listPublishedAnnouncements).mockResolvedValueOnce({
    items: [pinned({ pinned: false })],
  })
  const w1 = mountBanner()
  await flushPromises()
  expect(w1.find('[data-test="pinned-announcement-banner"]').exists()).toBe(false)
  w1.unmount()

  vi.mocked(api.listPublishedAnnouncements).mockRejectedValueOnce(new Error('offline'))
  const w2 = mountBanner()
  await flushPromises()
  expect(w2.find('[data-test="pinned-announcement-banner"]').exists()).toBe(false)
  w2.unmount()
})

it('renders pinned banner, persists dismiss per version, and reappears when updated', async () => {
  vi.mocked(api.listPublishedAnnouncements).mockResolvedValue({ items: [pinned()] })
  const w1 = mountBanner()
  await flushPromises()
  const banner = w1.get('[data-test="pinned-announcement-banner"]')
  expect(banner.text()).toContain('置顶 · 更新')
  expect(banner.text()).toContain('系统更新与数据口径说明')
  expect(banner.get('a').attributes('href')).toBe('/announcements')
  await w1.get('[data-test="dismiss-pinned-announcement"]').trigger('click')
  expect(w1.find('[data-test="pinned-announcement-banner"]').exists()).toBe(false)
  w1.unmount()

  const w2 = mountBanner()
  await flushPromises()
  expect(w2.find('[data-test="pinned-announcement-banner"]').exists()).toBe(false)
  w2.unmount()

  vi.mocked(api.listPublishedAnnouncements).mockResolvedValue({
    items: [pinned({ updatedAt: '2026-12-22T09:00:00Z', title: '更新后的置顶公告' })],
  })
  const w3 = mountBanner()
  await flushPromises()
  expect(w3.get('[data-test="pinned-announcement-banner"]').text()).toContain('更新后的置顶公告')
  w3.unmount()
})
