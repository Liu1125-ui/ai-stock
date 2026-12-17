import {flushPromises, mount, type VueWrapper} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {beforeEach, expect, it, vi} from 'vitest'
import {ApiError} from '../../../api/auth'
import type {Announcement, AnnouncementActionRecord, AnnouncementDetail} from '../../../api/announcements'
import {useAuthStore} from '../../../stores/auth'
import AdminAnnouncementsPage from './AdminAnnouncementsPage.vue'

const mocks = vi.hoisted(() => ({
  listAdminAnnouncements: vi.fn(),
  getAdminAnnouncement: vi.fn(),
  createAnnouncement: vi.fn(),
  updateAnnouncement: vi.fn(),
  actOnAnnouncement: vi.fn(),
  newAnnouncementRequestId: vi.fn(),
}))
vi.mock('../../../api/announcements', async importOriginal => {
  const actual = await importOriginal<typeof import('../../../api/announcements')>()
  return {...actual, ...mocks}
})

const adminId = '22222222-2222-2222-2222-222222222222'
const draftId = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'
const publishedId = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'
const offlineId = 'cccccccc-cccc-cccc-cccc-cccccccccccc'
const otherId = 'dddddddd-dddd-dddd-dddd-dddddddddddd'

const draft: Announcement = {
  announcementId: draftId, title: '系统维护通知', body: '第一行\n第二行', category: 'MAINTENANCE', status: 'DRAFT',
  pinned: true, revision: 1, publishedAt: null, createdBy: adminId, updatedBy: adminId,
  createdAt: '2026-12-16T00:00:00Z', updatedAt: '2026-12-16T00:00:00Z',
}
const published: Announcement = {
  ...draft, announcementId: publishedId, title: '已发布公告', category: 'NOTICE', status: 'PUBLISHED', pinned: false,
  revision: 2, publishedAt: '2026-12-17T00:00:00Z',
}
const offline: Announcement = {
  ...draft, announcementId: offlineId, title: '已下线公告', category: 'UPDATE', status: 'OFFLINE', pinned: false,
  revision: 3, publishedAt: '2026-12-16T00:00:00Z',
}

const createAction: AnnouncementActionRecord = {
  actionId: 'x1', announcementId: draftId, actorId: adminId, action: 'CREATE', fromStatus: null, toStatus: 'DRAFT',
  traceId: 'trace-create-0001', requestId: 'req-create-1', createdAt: '2026-12-16T00:00:00Z',
}
const updateAction1: AnnouncementActionRecord = {
  actionId: 'x2', announcementId: draftId, actorId: adminId, action: 'UPDATE', fromStatus: 'DRAFT', toStatus: 'DRAFT',
  traceId: 'trace-update-0001', requestId: 'req-update-1', createdAt: '2026-12-16T01:00:00Z',
}
const updateAction2: AnnouncementActionRecord = {
  ...updateAction1, actionId: 'x3', traceId: 'trace-update-0002', requestId: 'req-update-2', createdAt: '2026-12-16T02:00:00Z',
}
const updateAction3: AnnouncementActionRecord = {
  ...updateAction1, actionId: 'x4', traceId: 'trace-update-0003', requestId: 'req-3', createdAt: '2026-12-16T03:00:00Z',
}
const publishAction: AnnouncementActionRecord = {
  ...updateAction1, actionId: 'x5', action: 'PUBLISH', fromStatus: 'DRAFT', toStatus: 'PUBLISHED',
  traceId: 'trace-publish-0001', requestId: 'req-publish-1', createdAt: '2026-12-17T00:00:00Z',
}
const offlineAction: AnnouncementActionRecord = {
  ...publishAction, actionId: 'x6', action: 'OFFLINE', fromStatus: 'PUBLISHED', toStatus: 'OFFLINE',
  traceId: 'trace-offline-0001', requestId: 'req-offline-1', createdAt: '2026-12-17T01:00:00Z',
}
const republishAction: AnnouncementActionRecord = {
  ...publishAction, actionId: 'x7', fromStatus: 'OFFLINE', toStatus: 'PUBLISHED',
  traceId: 'trace-publish-0002', requestId: 'req-publish-2', createdAt: '2026-12-17T02:00:00Z',
}

function detail(overrides: Partial<Announcement> = {}, actions: AnnouncementActionRecord[] = [createAction]): AnnouncementDetail {
  return {announcement: {...draft, ...overrides}, actions}
}
function profile(role: 'USER' | 'ADMIN' = 'ADMIN', userId = 'admin-1') {
  return {userId, email: 'admin@example.com', nickname: '管理员', role, status: 'ENABLED' as const, emailVerified: true, experimentAllowed: false, revision: 0}
}
function mountPage(role: 'USER' | 'ADMIN' = 'ADMIN', userId = 'admin-1') {
  const pinia = createPinia()
  const auth = useAuthStore(pinia)
  auth.profile = profile(role, userId)
  return {wrapper: mount(AdminAnnouncementsPage, {global: {plugins: [pinia]}}), auth}
}
async function openFirst(wrapper: VueWrapper) {
  await wrapper.get('[data-test="admin-announcement-item"]').trigger('click')
  await flushPromises()
}

let idCounter = 0
beforeEach(() => {
  vi.resetAllMocks()
  idCounter = 0
  mocks.newAnnouncementRequestId.mockImplementation(() => `req-${++idCounter}`)
  mocks.listAdminAnnouncements.mockResolvedValue({items: [draft]})
  mocks.getAdminAnnouncement.mockResolvedValue(detail({}, [createAction]))
})

it('lists announcements, filters by status and opens detail with traceable history', async () => {
  mocks.listAdminAnnouncements.mockImplementation((status?: string) => Promise.resolve({
    items: status === 'DRAFT' ? [draft] : status === 'PUBLISHED' ? [published] : status === 'OFFLINE' ? [offline] : [draft, published, offline],
  }))
  const offlineDetail: AnnouncementDetail = {
    announcement: offline,
    actions: [
      {...createAction, announcementId: offlineId},
      {...updateAction1, announcementId: offlineId},
      {...publishAction, announcementId: offlineId},
      {...offlineAction, announcementId: offlineId},
    ],
  }
  mocks.getAdminAnnouncement.mockResolvedValue(offlineDetail)
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(1)
    expect(mocks.listAdminAnnouncements.mock.calls[0]).toEqual([''])
    expect(wrapper.findAll('[data-test="admin-announcement-item"]')).toHaveLength(3)
    expect(wrapper.text()).toContain('系统维护通知')
    expect(wrapper.text()).toContain('已发布公告')
    expect(wrapper.text()).toContain('已下线公告')
    expect(wrapper.text()).toContain('草稿')

    await wrapper.get('[data-test="admin-announcements-status-filter"]').setValue('PUBLISHED')
    await flushPromises()
    expect(mocks.listAdminAnnouncements).toHaveBeenLastCalledWith('PUBLISHED')
    const publishedListText = wrapper.get('[data-test="admin-announcements-list"]').text()
    expect(publishedListText).toContain('已发布公告')
    expect(publishedListText).not.toContain('系统维护通知')
    expect(publishedListText).not.toContain('已下线公告')
    // 切换筛选后清空详情选择。
    expect(wrapper.find('[data-test="announcement-detail-empty"]').exists()).toBe(true)

    await wrapper.get('[data-test="admin-announcements-status-filter"]').setValue('OFFLINE')
    await flushPromises()
    expect(mocks.listAdminAnnouncements).toHaveBeenLastCalledWith('OFFLINE')
    const offlineListText = wrapper.get('[data-test="admin-announcements-list"]').text()
    expect(offlineListText).toContain('已下线公告')
    expect(offlineListText).not.toContain('已发布公告')

    await openFirst(wrapper)
    expect(mocks.getAdminAnnouncement).toHaveBeenCalledWith(offlineId)
    expect(wrapper.get('[data-test="announcement-detail-title"]').text()).toBe('已下线公告')
    expect(wrapper.get('[data-test="announcement-detail-status"]').text()).toBe('已下线')
    expect(wrapper.get('[data-test="announcement-detail-published-at"]').text()).toContain('2026/12/16 08:00:00')
    const history = wrapper.findAll('[data-test="announcement-history-item"]')
    expect(history).toHaveLength(4)
    expect(history.map(item => item.get('[data-test="announcement-history-action"]').text())).toEqual(['创建', '编辑', '发布', '下线'])
    expect(history.map(item => item.get('[data-test="announcement-history-route"]').text())).toEqual([
      '— → 草稿', '草稿 → 草稿', '草稿 → 已发布', '已发布 → 已下线',
    ])
    expect(history[2]!.get('[data-test="announcement-history-trace"]').text()).toContain('trace-publish-0001')
    expect(history[3]!.get('[data-test="announcement-history-trace"]').text()).toContain('trace-offline-0001')
    expect(history[3]!.get('[data-test="announcement-history-actor"]').text()).toContain(adminId)
    expect(history[3]!.get('[data-test="announcement-history-request"]').text()).toContain('req-offline-1')
    expect(history[0]!.get('[data-test="announcement-history-time"]').text()).toContain('2026/12/16 08:00:00')
    // 已下线：可重新发布、不可下线；编辑入口仍在。
    expect(wrapper.get('[data-test="announcement-publish"]').text()).toBe('重新发布')
    expect(wrapper.find('[data-test="announcement-offline"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="announcement-edit-open"]').exists()).toBe(true)
  } finally {
    wrapper.unmount()
  }
})

it('creates a draft with local validation, idempotent retry and definite-rejection reset', async () => {
  const created = detail({title: '新公告', body: '新正文', category: 'UPDATE', pinned: false}, [
    {...createAction, traceId: 'trace-create-0001', requestId: 'req-1'},
  ])
  const created2 = detail({title: '第二个公告', body: '正文二', category: 'NOTICE', pinned: false}, [
    {...createAction, actionId: 'x9', traceId: 'trace-create-0002', requestId: 'req-3'},
  ])
  mocks.createAnnouncement
    .mockRejectedValueOnce(new ApiError('NETWORK_UNAVAILABLE', '连接失败，请稍后重试', 0))
    .mockResolvedValueOnce(created)
    .mockRejectedValueOnce(new ApiError('ANNOUNCEMENT_INPUT_INVALID', '公告分类不正确', 422))
    .mockResolvedValueOnce(created2)
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    // 空表单本地拦截。
    await wrapper.get('[data-test="announcement-create-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.createAnnouncement).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="announcement-create-errors"]').text()).toContain('请填写公告标题。')
    expect(wrapper.get('[data-test="announcement-create-errors"]').text()).toContain('请填写公告正文。')
    // 超长正文本地拦截。
    await wrapper.get('[data-test="announcement-create-title"]').setValue('新公告')
    await wrapper.get('[data-test="announcement-create-body"]').setValue('文'.repeat(4001))
    await wrapper.get('[data-test="announcement-create-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.createAnnouncement).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="announcement-create-errors"]').text()).toContain('公告正文最多 4000 个字符。')

    // 合法内容：首次网络失败保留 requestId；内容不变再次提交沿用原编号。
    await wrapper.get('[data-test="announcement-create-title"]').setValue('  系统维护通知  ')
    await wrapper.get('[data-test="announcement-create-category"]').setValue('MAINTENANCE')
    await wrapper.get('[data-test="announcement-create-pinned"]').setValue(true)
    await wrapper.get('[data-test="announcement-create-body"]').setValue('第一行\n第二行')
    await wrapper.get('[data-test="announcement-create-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.createAnnouncement).toHaveBeenCalledTimes(1)
    expect(mocks.createAnnouncement.mock.calls[0]![0]).toEqual({
      requestId: 'req-1', title: '系统维护通知', body: '第一行\n第二行', category: 'MAINTENANCE', pinned: true,
    })
    expect(wrapper.get('[data-test="announcement-create-error"]').text()).toContain('连接失败，请稍后重试')
    expect(wrapper.get('[data-test="announcement-create-error"]').text()).toContain('沿用原请求编号')
    await wrapper.get('[data-test="announcement-create-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.createAnnouncement).toHaveBeenCalledTimes(2)
    expect(mocks.createAnnouncement.mock.calls[1]![0]).toEqual({
      requestId: 'req-1', title: '系统维护通知', body: '第一行\n第二行', category: 'MAINTENANCE', pinned: true,
    })
    expect(mocks.newAnnouncementRequestId).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-test="announcement-create-notice"]').text()).toContain('公告已创建（草稿）')
    expect((wrapper.get('[data-test="announcement-create-title"]').element as HTMLInputElement).value).toBe('')
    expect((wrapper.get('[data-test="announcement-create-body"]').element as HTMLTextAreaElement).value).toBe('')
    expect(wrapper.get('[data-test="announcement-detail-title"]').text()).toBe('新公告')
    expect(wrapper.get('[data-test="announcement-history-trace"]').text()).toContain('trace-create-0001')
    expect(wrapper.find('[data-test="announcement-history-action"]').text()).toBe('创建')
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(2)

    // 明确 422：清除待确认编号；同内容重试使用新编号。
    await wrapper.get('[data-test="announcement-create-title"]').setValue('第二个公告')
    await wrapper.get('[data-test="announcement-create-body"]').setValue('正文二')
    await wrapper.get('[data-test="announcement-create-form"]').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[data-test="announcement-create-error"]').text()).toContain('公告分类不正确')
    expect(wrapper.get('[data-test="announcement-create-error"]').text()).not.toContain('沿用原请求编号')
    expect(mocks.createAnnouncement.mock.calls[2]![0]).toMatchObject({requestId: 'req-2'})
    await wrapper.get('[data-test="announcement-create-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.createAnnouncement).toHaveBeenCalledTimes(4)
    expect(mocks.createAnnouncement.mock.calls[3]![0]).toMatchObject({requestId: 'req-3'})
    expect(mocks.newAnnouncementRequestId).toHaveBeenCalledTimes(3)
    expect(wrapper.get('[data-test="announcement-create-notice"]').text()).toContain('公告已创建（草稿）')
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(3)
  } finally {
    wrapper.unmount()
  }
})

it('edits with expectedRevision, retries idempotently and refreshes after a revision conflict', async () => {
  const edited = detail({title: '修订标题', body: '修订正文', category: 'UPDATE', pinned: false, revision: 2, updatedAt: '2026-12-17T01:00:00Z'},
    [createAction, updateAction1])
  const latest = detail({title: '他人已更新标题', body: '他人的正文', revision: 3, updatedAt: '2026-12-17T02:00:00Z'},
    [createAction, updateAction1, updateAction2])
  const final = detail({title: '再次更新', body: '修订正文', category: 'UPDATE', pinned: false, revision: 4, updatedAt: '2026-12-17T03:00:00Z'},
    [createAction, updateAction1, updateAction2, updateAction3])
  mocks.getAdminAnnouncement.mockReset()
  mocks.getAdminAnnouncement.mockResolvedValueOnce(detail({}, [createAction])).mockResolvedValueOnce(latest)
  mocks.updateAnnouncement
    .mockRejectedValueOnce(new ApiError('NETWORK_UNAVAILABLE', '连接失败，请稍后重试', 0))
    .mockResolvedValueOnce(edited)
    .mockRejectedValueOnce(new ApiError('ANNOUNCEMENT_REVISION_CONFLICT', '公告已被更新，请刷新后重试', 409))
    .mockResolvedValueOnce(final)
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await openFirst(wrapper)
    await wrapper.get('[data-test="announcement-edit-open"]').trigger('click')
    await flushPromises()
    // 编辑表单预填当前公告；空标题本地拦截。
    expect((wrapper.get('[data-test="announcement-edit-title"]').element as HTMLInputElement).value).toBe('系统维护通知')
    expect((wrapper.get('[data-test="announcement-edit-body"]').element as HTMLTextAreaElement).value).toBe('第一行\n第二行')
    await wrapper.get('[data-test="announcement-edit-title"]').setValue('   ')
    await wrapper.get('[data-test="announcement-edit-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.updateAnnouncement).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="announcement-edit-errors"]').text()).toContain('请填写公告标题。')

    // 合法编辑：网络失败后同内容重试沿用 req-1。
    await wrapper.get('[data-test="announcement-edit-title"]').setValue('  修订标题  ')
    await wrapper.get('[data-test="announcement-edit-category"]').setValue('UPDATE')
    await wrapper.get('[data-test="announcement-edit-pinned"]').setValue(false)
    await wrapper.get('[data-test="announcement-edit-body"]').setValue('修订正文')
    await wrapper.get('[data-test="announcement-edit-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.updateAnnouncement).toHaveBeenCalledTimes(1)
    expect(mocks.updateAnnouncement.mock.calls[0]).toEqual([draftId, {
      requestId: 'req-1', title: '修订标题', body: '修订正文', category: 'UPDATE', pinned: false, expectedRevision: 1,
    }])
    expect(wrapper.get('[data-test="announcement-edit-error"]').text()).toContain('连接失败，请稍后重试')
    expect(wrapper.get('[data-test="announcement-edit-error"]').text()).toContain('沿用原请求编号')
    await wrapper.get('[data-test="announcement-edit-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.updateAnnouncement).toHaveBeenCalledTimes(2)
    expect(mocks.updateAnnouncement.mock.calls[1]).toEqual([draftId, {
      requestId: 'req-1', title: '修订标题', body: '修订正文', category: 'UPDATE', pinned: false, expectedRevision: 1,
    }])
    expect(mocks.newAnnouncementRequestId).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-test="announcement-action-notice"]').text()).toBe('公告修改已保存。')
    expect(wrapper.get('[data-test="announcement-detail-title"]').text()).toBe('修订标题')
    expect(wrapper.find('[data-test="announcement-edit-form"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('trace-update-0001')
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(2)

    // 版本冲突：刷新最新详情与列表，退出编辑并提示；再次编辑以最新版本 + 新编号提交。
    await wrapper.get('[data-test="announcement-edit-open"]').trigger('click')
    await wrapper.get('[data-test="announcement-edit-title"]').setValue('冲突标题')
    await wrapper.get('[data-test="announcement-edit-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.updateAnnouncement).toHaveBeenCalledTimes(3)
    expect(mocks.updateAnnouncement.mock.calls[2]).toEqual([draftId, {
      requestId: 'req-2', title: '冲突标题', body: '修订正文', category: 'UPDATE', pinned: false, expectedRevision: 2,
    }])
    expect(mocks.getAdminAnnouncement).toHaveBeenCalledTimes(2)
    expect(wrapper.get('[data-test="announcement-action-error"]').text()).toContain('公告已被更新，已刷新最新状态，请确认后重试。')
    expect(wrapper.get('[data-test="announcement-detail-title"]').text()).toBe('他人已更新标题')
    expect(wrapper.get('[data-test="announcement-detail-revision"]').text()).toBe('版本 3')
    expect(wrapper.find('[data-test="announcement-edit-form"]').exists()).toBe(false)
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(3)

    await wrapper.get('[data-test="announcement-edit-open"]').trigger('click')
    expect((wrapper.get('[data-test="announcement-edit-title"]').element as HTMLInputElement).value).toBe('他人已更新标题')
    await wrapper.get('[data-test="announcement-edit-title"]').setValue('再次更新')
    await wrapper.get('[data-test="announcement-edit-category"]').setValue('UPDATE')
    await wrapper.get('[data-test="announcement-edit-pinned"]').setValue(false)
    await wrapper.get('[data-test="announcement-edit-body"]').setValue('修订正文')
    await wrapper.get('[data-test="announcement-edit-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.updateAnnouncement).toHaveBeenCalledTimes(4)
    expect(mocks.updateAnnouncement.mock.calls[3]).toEqual([draftId, {
      requestId: 'req-3', title: '再次更新', body: '修订正文', category: 'UPDATE', pinned: false, expectedRevision: 3,
    }])
    expect(mocks.newAnnouncementRequestId).toHaveBeenCalledTimes(3)
    expect(wrapper.get('[data-test="announcement-action-notice"]').text()).toBe('公告修改已保存。')
    expect(wrapper.get('[data-test="announcement-detail-title"]').text()).toBe('再次更新')
    expect(wrapper.get('[data-test="announcement-detail-revision"]').text()).toBe('版本 4')
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(4)
  } finally {
    wrapper.unmount()
  }
})

it('publishes, takes offline and republishes with idempotent retry', async () => {
  const publishedDetail = detail({status: 'PUBLISHED', revision: 2, publishedAt: '2026-12-17T00:00:00Z', updatedAt: '2026-12-17T00:00:00Z'},
    [createAction, publishAction])
  const offlineDetail = detail({status: 'OFFLINE', revision: 3, publishedAt: '2026-12-17T00:00:00Z', updatedAt: '2026-12-17T01:00:00Z'},
    [createAction, publishAction, offlineAction])
  const republishedDetail = detail({status: 'PUBLISHED', revision: 4, publishedAt: '2026-12-17T02:00:00Z', updatedAt: '2026-12-17T02:00:00Z'},
    [createAction, publishAction, offlineAction, republishAction])
  mocks.actOnAnnouncement
    .mockRejectedValueOnce(new ApiError('NETWORK_UNAVAILABLE', '连接失败，请稍后重试', 0))
    .mockResolvedValueOnce(publishedDetail)
    .mockResolvedValueOnce(offlineDetail)
    .mockResolvedValueOnce(republishedDetail)
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await openFirst(wrapper)
    expect(wrapper.get('[data-test="announcement-publish"]').text()).toBe('发布公告')
    expect(wrapper.find('[data-test="announcement-offline"]').exists()).toBe(false)

    // 发布：网络失败保留 requestId；同内容重试沿用原编号。
    await wrapper.get('[data-test="announcement-publish"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnAnnouncement).toHaveBeenCalledTimes(1)
    expect(mocks.actOnAnnouncement.mock.calls[0]).toEqual([draftId, {requestId: 'req-1', action: 'PUBLISH', expectedRevision: 1}])
    expect(wrapper.get('[data-test="announcement-action-error"]').text()).toContain('连接失败，请稍后重试')
    expect(wrapper.get('[data-test="announcement-action-error"]').text()).toContain('沿用原请求编号')
    await wrapper.get('[data-test="announcement-publish"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnAnnouncement).toHaveBeenCalledTimes(2)
    expect(mocks.actOnAnnouncement.mock.calls[1]).toEqual([draftId, {requestId: 'req-1', action: 'PUBLISH', expectedRevision: 1}])
    expect(mocks.newAnnouncementRequestId).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-test="announcement-action-notice"]').text()).toBe('公告已发布，用户公告页可见。')
    expect(wrapper.get('[data-test="announcement-detail-status"]').text()).toBe('已发布')
    expect(wrapper.get('[data-test="announcement-detail-revision"]').text()).toBe('版本 2')
    expect(wrapper.get('[data-test="announcement-detail-published-at"]').text()).toContain('2026/12/17 08:00:00')
    expect(wrapper.find('[data-test="announcement-publish"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="announcement-offline"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('trace-publish-0001')
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(2)

    // 下线：PUBLISHED→OFFLINE，保留发布时间；随后可重新发布。
    await wrapper.get('[data-test="announcement-offline"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnAnnouncement.mock.calls[2]).toEqual([draftId, {requestId: 'req-2', action: 'OFFLINE', expectedRevision: 2}])
    expect(wrapper.get('[data-test="announcement-action-notice"]').text()).toBe('公告已下线，用户公告页不再可见。')
    expect(wrapper.get('[data-test="announcement-detail-status"]').text()).toBe('已下线')
    expect(wrapper.get('[data-test="announcement-detail-revision"]').text()).toBe('版本 3')
    expect(wrapper.find('[data-test="announcement-offline"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="announcement-publish"]').text()).toBe('重新发布')
    expect(wrapper.text()).toContain('trace-offline-0001')
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(3)

    await wrapper.get('[data-test="announcement-publish"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnAnnouncement.mock.calls[3]).toEqual([draftId, {requestId: 'req-3', action: 'PUBLISH', expectedRevision: 3}])
    expect(wrapper.get('[data-test="announcement-action-notice"]').text()).toBe('公告已发布，用户公告页可见。')
    expect(wrapper.get('[data-test="announcement-detail-status"]').text()).toBe('已发布')
    expect(wrapper.get('[data-test="announcement-detail-published-at"]').text()).toContain('2026/12/17 10:00:00')
    expect(wrapper.text()).toContain('trace-publish-0002')
    expect(mocks.newAnnouncementRequestId).toHaveBeenCalledTimes(3)
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(4)
  } finally {
    wrapper.unmount()
  }
})

it('refreshes the latest state after status or revision conflicts and retries with fresh ids', async () => {
  const publishedDetail = detail({status: 'PUBLISHED', revision: 2, publishedAt: '2026-12-17T00:00:00Z'},
    [createAction, publishAction])
  const offlineDetail = detail({status: 'OFFLINE', revision: 3, publishedAt: '2026-12-17T00:00:00Z'},
    [createAction, publishAction, offlineAction])
  const republishedDetail = detail({status: 'PUBLISHED', revision: 4, publishedAt: '2026-12-17T02:00:00Z'},
    [createAction, publishAction, offlineAction, republishAction])
  mocks.getAdminAnnouncement.mockReset()
  mocks.getAdminAnnouncement
    .mockResolvedValueOnce(detail({}, [createAction]))
    .mockResolvedValueOnce(publishedDetail)
    .mockResolvedValueOnce(offlineDetail)
  mocks.actOnAnnouncement
    .mockRejectedValueOnce(new ApiError('ANNOUNCEMENT_STATUS_INVALID', '当前公告状态不支持该操作', 422))
    .mockRejectedValueOnce(new ApiError('ANNOUNCEMENT_REVISION_CONFLICT', '公告已被更新，请刷新后重试', 409))
    .mockResolvedValueOnce(republishedDetail)
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await openFirst(wrapper)
    // 另一个管理员已发布：PUBLISH 返回 422 → 刷新为已发布，发布按钮消失、下线按钮出现。
    await wrapper.get('[data-test="announcement-publish"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="announcement-action-error"]').text()).toBe('当前公告状态不支持该操作，已刷新最新状态。')
    expect(wrapper.get('[data-test="announcement-detail-status"]').text()).toBe('已发布')
    expect(wrapper.find('[data-test="announcement-publish"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="announcement-offline"]').exists()).toBe(true)
    expect(mocks.getAdminAnnouncement).toHaveBeenCalledTimes(2)

    // 另一个管理员已下线：OFFLINE 返回 409 → 刷新为已下线，展示“重新发布”。
    await wrapper.get('[data-test="announcement-offline"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="announcement-action-error"]').text()).toBe('公告已被更新，已刷新最新状态，请确认后重试。')
    expect(wrapper.get('[data-test="announcement-detail-status"]').text()).toBe('已下线')
    expect(wrapper.get('[data-test="announcement-detail-revision"]').text()).toBe('版本 3')
    expect(wrapper.find('[data-test="announcement-offline"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="announcement-publish"]').text()).toBe('重新发布')
    expect(mocks.getAdminAnnouncement).toHaveBeenCalledTimes(3)

    // 重试使用刷新后的 revision 与新 requestId。
    await wrapper.get('[data-test="announcement-publish"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnAnnouncement.mock.calls[2]).toEqual([draftId, {requestId: 'req-3', action: 'PUBLISH', expectedRevision: 3}])
    expect(wrapper.get('[data-test="announcement-detail-status"]').text()).toBe('已发布')
    expect(mocks.newAnnouncementRequestId).toHaveBeenCalledTimes(3)
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(4)
  } finally {
    wrapper.unmount()
  }
})

it('clears the pending requestId after a request conflict and refreshes the latest detail', async () => {
  const latest = detail({title: '已被其他操作更新', revision: 2, updatedAt: '2026-12-17T01:00:00Z'}, [createAction, updateAction1])
  const saved = detail({title: '修订标题', revision: 3, updatedAt: '2026-12-17T02:00:00Z'}, [createAction, updateAction1, updateAction2])
  mocks.getAdminAnnouncement.mockReset()
  mocks.getAdminAnnouncement.mockResolvedValueOnce(detail({}, [createAction])).mockResolvedValueOnce(latest)
  mocks.updateAnnouncement
    .mockRejectedValueOnce(new ApiError('ANNOUNCEMENT_REQUEST_CONFLICT', '请求编号已用于其他公告操作，请生成新编号后重试', 409))
    .mockResolvedValueOnce(saved)
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await openFirst(wrapper)
    await wrapper.get('[data-test="announcement-edit-open"]').trigger('click')
    await wrapper.get('[data-test="announcement-edit-title"]').setValue('修订标题')
    await wrapper.get('[data-test="announcement-edit-form"]').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[data-test="announcement-action-error"]').text()).toBe('请求编号已用于其他公告操作，请重新提交。')
    expect(wrapper.get('[data-test="announcement-detail-title"]').text()).toBe('已被其他操作更新')
    expect(wrapper.get('[data-test="announcement-detail-revision"]').text()).toBe('版本 2')
    expect(wrapper.find('[data-test="announcement-edit-form"]').exists()).toBe(false)

    // 再次编辑提交：待确认编号已清除且 revision 已刷新，使用新编号。
    await wrapper.get('[data-test="announcement-edit-open"]').trigger('click')
    await wrapper.get('[data-test="announcement-edit-title"]').setValue('修订标题')
    await wrapper.get('[data-test="announcement-edit-form"]').trigger('submit')
    await flushPromises()
    expect(mocks.updateAnnouncement).toHaveBeenCalledTimes(2)
    expect(mocks.updateAnnouncement.mock.calls[0]![1]).toMatchObject({requestId: 'req-1', expectedRevision: 1})
    expect(mocks.updateAnnouncement.mock.calls[1]![1]).toMatchObject({requestId: 'req-2', expectedRevision: 2})
    expect(wrapper.get('[data-test="announcement-detail-title"]').text()).toBe('修订标题')
    expect(wrapper.get('[data-test="announcement-action-notice"]').text()).toBe('公告修改已保存。')
  } finally {
    wrapper.unmount()
  }
})

it('shows empty, loading and load-failure states with a working retry', async () => {
  mocks.listAdminAnnouncements.mockResolvedValueOnce({items: []})
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    expect(wrapper.get('[data-test="admin-announcements-empty"]').text()).toBe('当前筛选条件下暂无公告。')

    mocks.listAdminAnnouncements.mockRejectedValueOnce(new ApiError('INTERNAL_ERROR', '服务暂时不可用', 500))
    await wrapper.get('[data-test="admin-announcements-refresh"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="admin-announcements-error"]').text()).toContain('服务暂不可用，请稍后重试。')

    mocks.listAdminAnnouncements.mockResolvedValueOnce({items: [draft]})
    await wrapper.get('[data-test="admin-announcements-retry"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="admin-announcements-error"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('系统维护通知')
  } finally {
    wrapper.unmount()
  }
})

it('shows a loading state while the first list request is pending', async () => {
  let resolveList!: (value: {items: Announcement[]}) => void
  mocks.listAdminAnnouncements.mockImplementationOnce(() => new Promise(resolve => { resolveList = resolve }))
  const {wrapper} = mountPage()
  try {
    expect(wrapper.get('[data-test="admin-announcements-loading"]').text()).toBe('正在加载公告列表…')
    resolveList({items: [draft]})
    await flushPromises()
    expect(wrapper.text()).toContain('系统维护通知')
    expect(wrapper.find('[data-test="admin-announcements-loading"]').exists()).toBe(false)
  } finally {
    wrapper.unmount()
  }
})

it('denies non-admin profiles and API 403 without loading announcements', async () => {
  const denied = mountPage('USER')
  try {
    await flushPromises()
    expect(denied.wrapper.get('[data-test="admin-announcements-denied"]').text()).toBe('仅管理员可以访问公告管理。')
    expect(denied.wrapper.text()).not.toContain('公告列表')
    expect(mocks.listAdminAnnouncements).not.toHaveBeenCalled()
  } finally {
    denied.wrapper.unmount()
  }

  mocks.listAdminAnnouncements.mockRejectedValueOnce(new ApiError('ACCESS_DENIED', '没有执行该操作的权限', 403))
  const apiDenied = mountPage()
  try {
    await flushPromises()
    expect(apiDenied.wrapper.get('[data-test="admin-announcements-denied"]').text()).toBe('仅管理员可以访问公告管理。')
    expect(apiDenied.wrapper.find('[data-test="admin-announcements-list"]').exists()).toBe(false)
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(1)
  } finally {
    apiDenied.wrapper.unmount()
  }
})

it('handles login expiry and missing announcement detail without keeping stale state', async () => {
  mocks.listAdminAnnouncements.mockRejectedValueOnce(new ApiError('AUTH_REQUIRED', '请先登录', 401))
  const expired = mountPage()
  try {
    await flushPromises()
    expect(expired.wrapper.get('[data-test="admin-announcements-error"]').text()).toContain('请先登录后再使用公告管理。')
  } finally {
    expired.wrapper.unmount()
  }

  mocks.listAdminAnnouncements.mockReset()
  mocks.listAdminAnnouncements.mockResolvedValue({items: [draft]})
  mocks.getAdminAnnouncement.mockReset()
  mocks.getAdminAnnouncement.mockRejectedValueOnce(new ApiError('ANNOUNCEMENT_NOT_FOUND', '公告不存在', 404))
  const missing = mountPage()
  try {
    await flushPromises()
    await openFirst(missing.wrapper)
    expect(missing.wrapper.get('[data-test="announcement-detail-error"]').text()).toBe('该公告不存在或已被移除。')
    expect(missing.wrapper.find('[data-test="announcement-detail-title"]').exists()).toBe(false)
    // 初始 + 404 后刷新各 1 次。
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(2)
  } finally {
    missing.wrapper.unmount()
  }
})

it('handles not-found and forbidden action outcomes without keeping stale detail', async () => {
  mocks.actOnAnnouncement.mockRejectedValueOnce(new ApiError('ANNOUNCEMENT_NOT_FOUND', '公告不存在', 404))
  const missing = mountPage()
  try {
    await flushPromises()
    await openFirst(missing.wrapper)
    await missing.wrapper.get('[data-test="announcement-publish"]').trigger('click')
    await flushPromises()
    expect(missing.wrapper.get('[data-test="announcement-action-error"]').text()).toBe('该公告不存在或已被移除。')
    expect(missing.wrapper.find('[data-test="announcement-detail-title"]').exists()).toBe(false)
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(2)
  } finally {
    missing.wrapper.unmount()
  }

  mocks.listAdminAnnouncements.mockReset()
  mocks.listAdminAnnouncements.mockResolvedValue({items: [draft]})
  mocks.getAdminAnnouncement.mockReset()
  mocks.getAdminAnnouncement.mockResolvedValue(detail({}, [createAction]))
  mocks.actOnAnnouncement.mockReset()
  mocks.actOnAnnouncement.mockRejectedValueOnce(new ApiError('ACCESS_DENIED', '没有执行该操作的权限', 403))
  const forbidden = mountPage()
  try {
    await flushPromises()
    await openFirst(forbidden.wrapper)
    await forbidden.wrapper.get('[data-test="announcement-publish"]').trigger('click')
    await flushPromises()
    expect(forbidden.wrapper.get('[data-test="admin-announcements-denied"]').text()).toBe('仅管理员可以访问公告管理。')
    expect(forbidden.wrapper.find('[data-test="announcement-detail-title"]').exists()).toBe(false)
  } finally {
    forbidden.wrapper.unmount()
  }
})

it('clears data and reloads for a new admin, then blocks a non-admin session', async () => {
  const other: Announcement = {...draft, announcementId: otherId, title: '另一位管理员的公告'}
  mocks.listAdminAnnouncements
    .mockResolvedValueOnce({items: [draft]})
    .mockResolvedValueOnce({items: [other]})
  const {wrapper, auth} = mountPage('ADMIN', 'admin-1')
  try {
    await flushPromises()
    await openFirst(wrapper)
    expect(wrapper.get('[data-test="announcement-detail-title"]').text()).toBe('系统维护通知')

    auth.profile = profile('ADMIN', 'admin-2')
    await flushPromises()
    expect(wrapper.text()).not.toContain('系统维护通知')
    expect(wrapper.text()).toContain('另一位管理员的公告')
    expect(wrapper.find('[data-test="announcement-detail-title"]').exists()).toBe(false)
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(2)
    expect(mocks.getAdminAnnouncement).toHaveBeenCalledTimes(1)

    auth.profile = profile('USER', 'user-x')
    await flushPromises()
    expect(wrapper.get('[data-test="admin-announcements-denied"]').text()).toBe('仅管理员可以访问公告管理。')
    expect(wrapper.text()).not.toContain('另一位管理员的公告')
    expect(mocks.listAdminAnnouncements).toHaveBeenCalledTimes(2)
  } finally {
    wrapper.unmount()
  }
})

it('ignores a stale list response that resolves after switching admins', async () => {
  let resolveFirst!: (value: {items: Announcement[]}) => void
  const other: Announcement = {...draft, announcementId: otherId, title: '另一位管理员的公告'}
  mocks.listAdminAnnouncements
    .mockImplementationOnce(() => new Promise(resolve => { resolveFirst = resolve }))
    .mockResolvedValueOnce({items: [other]})
  const {wrapper, auth} = mountPage('ADMIN', 'admin-1')
  try {
    auth.profile = profile('ADMIN', 'admin-2')
    await flushPromises()
    resolveFirst({items: [draft]})
    await flushPromises()
    expect(wrapper.text()).not.toContain('系统维护通知')
    expect(wrapper.text()).toContain('另一位管理员的公告')
  } finally {
    wrapper.unmount()
  }
})
