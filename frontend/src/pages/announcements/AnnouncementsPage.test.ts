import {flushPromises, mount} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {beforeEach, expect, it, vi} from 'vitest'
import {ApiError} from '../../api/auth'
import type {PublishedAnnouncement} from '../../api/announcements'
import {useAuthStore} from '../../stores/auth'
import AnnouncementsPage from './AnnouncementsPage.vue'

const mocks = vi.hoisted(() => ({listPublishedAnnouncements: vi.fn()}))
vi.mock('../../api/announcements', async importOriginal => {
  const actual = await importOriginal<typeof import('../../api/announcements')>()
  return {...actual, ...mocks}
})

const pinned: PublishedAnnouncement = {
  announcementId: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', title: '系统维护通知', body: '第一行\n第二行', category: 'MAINTENANCE',
  pinned: true, publishedAt: '2026-12-17T00:00:00Z', createdAt: '2026-12-16T00:00:00Z', updatedAt: '2026-12-17T00:00:00Z',
}
const plain: PublishedAnnouncement = {
  announcementId: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', title: '功能更新公告', body: '新功能已上线', category: 'UPDATE',
  pinned: false, publishedAt: '2026-12-16T00:00:00Z', createdAt: '2026-12-15T00:00:00Z', updatedAt: '2026-12-16T00:00:00Z',
}

function profile(userId = 'user-1') {
  return {userId, email: 'owner@example.com', nickname: '测试', role: 'USER' as const, status: 'ENABLED' as const, emailVerified: true, experimentAllowed: false, revision: 0}
}
function mountPage(userId: string | null = 'user-1') {
  const pinia = createPinia()
  const auth = useAuthStore(pinia)
  auth.profile = userId === null ? null : profile(userId)
  return {wrapper: mount(AnnouncementsPage, {global: {plugins: [pinia]}}), auth}
}

beforeEach(() => {
  vi.resetAllMocks()
  mocks.listPublishedAnnouncements.mockResolvedValue({items: [pinned, plain]})
})

it('lists published announcements with pinned first, category, body and published time', async () => {
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    expect(mocks.listPublishedAnnouncements).toHaveBeenCalledTimes(1)
    expect(mocks.listPublishedAnnouncements.mock.calls[0]).toEqual([])
    expect(wrapper.find('[data-test="announcements-page"]').exists()).toBe(true)
    const items = wrapper.findAll('[data-test="announcement-item"]')
    expect(items).toHaveLength(2)
    // 顺序保持服务端“置顶优先、发布时间倒序”的结果，不在前端重排。
    expect(items[0]!.attributes('data-announcement-id')).toBe(pinned.announcementId)
    expect(items[0]!.attributes('data-pinned')).toBe('true')
    expect(items[0]!.get('[data-test="announcement-pinned"]').text()).toBe('置顶')
    expect(items[0]!.get('[data-test="announcement-title"]').text()).toBe('系统维护通知')
    expect(items[0]!.get('[data-test="announcement-category"]').text()).toBe('维护')
    expect(items[0]!.get('[data-test="announcement-body"]').text()).toBe('第一行\n第二行')
    expect(items[0]!.get('[data-test="announcement-published-at"]').text()).toContain('2026/12/17 08:00:00')
    expect(items[1]!.attributes('data-pinned')).toBe('false')
    expect(items[1]!.find('[data-test="announcement-pinned"]').exists()).toBe(false)
    expect(items[1]!.get('[data-test="announcement-category"]').text()).toBe('更新')
    expect(items[1]!.get('[data-test="announcement-published-at"]').text()).toContain('2026/12/16 08:00:00')
    expect(wrapper.find('[data-test="announcements-list"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="announcements-loading"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="announcements-empty"]').exists()).toBe(false)
  } finally {
    wrapper.unmount()
  }
})

it('refreshes the list and reflects the latest published announcements', async () => {
  mocks.listPublishedAnnouncements
    .mockResolvedValueOnce({items: [pinned]})
    .mockResolvedValueOnce({items: [pinned, plain]})
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    expect(wrapper.findAll('[data-test="announcement-item"]')).toHaveLength(1)
    await wrapper.get('[data-test="announcements-refresh"]').trigger('click')
    await flushPromises()
    expect(mocks.listPublishedAnnouncements).toHaveBeenCalledTimes(2)
    expect(wrapper.findAll('[data-test="announcement-item"]')).toHaveLength(2)
    expect(wrapper.text()).toContain('功能更新公告')
  } finally {
    wrapper.unmount()
  }
})

it('shows empty, loading and load-failure states with a working retry', async () => {
  mocks.listPublishedAnnouncements.mockResolvedValueOnce({items: []})
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    expect(wrapper.get('[data-test="announcements-empty"]').text()).toBe('暂无已发布公告。')
    expect(wrapper.find('[data-test="announcements-list"]').exists()).toBe(false)

    mocks.listPublishedAnnouncements.mockRejectedValueOnce(new ApiError('INTERNAL_ERROR', '服务暂时不可用', 500))
    await wrapper.get('[data-test="announcements-refresh"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="announcements-error"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('服务暂不可用，请稍后重试。')

    mocks.listPublishedAnnouncements.mockResolvedValueOnce({items: [pinned]})
    await wrapper.get('[data-test="announcements-retry"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="announcements-error"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('系统维护通知')
  } finally {
    wrapper.unmount()
  }
})

it('shows a loading state while the first list request is pending', async () => {
  let resolveList!: (value: {items: PublishedAnnouncement[]}) => void
  mocks.listPublishedAnnouncements.mockImplementationOnce(() => new Promise(resolve => { resolveList = resolve }))
  const {wrapper} = mountPage()
  try {
    expect(wrapper.get('[data-test="announcements-loading"]').text()).toBe('正在加载公告…')
    resolveList({items: [pinned]})
    await flushPromises()
    expect(wrapper.text()).toContain('系统维护通知')
    expect(wrapper.find('[data-test="announcements-loading"]').exists()).toBe(false)
  } finally {
    wrapper.unmount()
  }
})

it('maps login expiry and permission failures with explicit messages', async () => {
  mocks.listPublishedAnnouncements.mockRejectedValueOnce(new ApiError('AUTH_REQUIRED', '请先登录', 401))
  const first = mountPage()
  try {
    await flushPromises()
    expect(first.wrapper.get('[data-test="announcements-error"]').text()).toContain('请先登录后再查看公告。')
  } finally {
    first.wrapper.unmount()
  }

  mocks.listPublishedAnnouncements.mockRejectedValueOnce(new ApiError('ACCESS_DENIED', '没有执行该操作的权限', 403))
  const second = mountPage()
  try {
    await flushPromises()
    expect(second.wrapper.get('[data-test="announcements-error"]').text()).toContain('没有执行该操作的权限。')
  } finally {
    second.wrapper.unmount()
  }
})

it('asks unauthenticated visitors to log in without calling the server', async () => {
  const {wrapper} = mountPage(null)
  try {
    await flushPromises()
    expect(mocks.listPublishedAnnouncements).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="announcements-login"]').text()).toBe('请先登录后查看公告。')
    expect((wrapper.get('[data-test="announcements-refresh"]').element as HTMLButtonElement).disabled).toBe(true)
  } finally {
    wrapper.unmount()
  }
})

it('clears the previous account data and reloads when the account changes', async () => {
  const other: PublishedAnnouncement = {...plain, announcementId: 'cccccccc-cccc-cccc-cccc-cccccccccccc', title: '另一位用户可见的公告'}
  mocks.listPublishedAnnouncements.mockResolvedValueOnce({items: [pinned]}).mockResolvedValueOnce({items: [other]})
  const {wrapper, auth} = mountPage('user-1')
  try {
    await flushPromises()
    expect(wrapper.text()).toContain('系统维护通知')
    auth.profile = profile('user-2')
    await flushPromises()
    expect(wrapper.text()).not.toContain('系统维护通知')
    expect(wrapper.text()).toContain('另一位用户可见的公告')
    expect(mocks.listPublishedAnnouncements).toHaveBeenCalledTimes(2)
  } finally {
    wrapper.unmount()
  }
})

it('ignores a stale list response that resolves after switching accounts', async () => {
  let resolveFirst!: (value: {items: PublishedAnnouncement[]}) => void
  const other: PublishedAnnouncement = {...plain, announcementId: 'cccccccc-cccc-cccc-cccc-cccccccccccc', title: '另一位用户可见的公告'}
  mocks.listPublishedAnnouncements
    .mockImplementationOnce(() => new Promise(resolve => { resolveFirst = resolve }))
    .mockResolvedValueOnce({items: [other]})
  const {wrapper, auth} = mountPage('user-1')
  try {
    auth.profile = profile('user-2')
    await flushPromises()
    resolveFirst({items: [pinned]})
    await flushPromises()
    expect(wrapper.text()).not.toContain('系统维护通知')
    expect(wrapper.text()).toContain('另一位用户可见的公告')
  } finally {
    wrapper.unmount()
  }
})
