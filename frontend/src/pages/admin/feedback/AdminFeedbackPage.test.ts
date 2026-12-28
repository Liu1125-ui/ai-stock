import {flushPromises, mount} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {beforeEach, expect, it, vi} from 'vitest'
import {ApiError} from '../../../api/auth'
import type {AdminFeedbackDetail, FeedbackActionRecord, FeedbackMessage, FeedbackTicket} from '../../../api/feedback'
import {useAuthStore} from '../../../stores/auth'
import AdminFeedbackPage from './AdminFeedbackPage.vue'

const mocks = vi.hoisted(() => ({
  listAdminFeedback: vi.fn(),
  getAdminFeedback: vi.fn(),
  actOnAdminFeedback: vi.fn(),
  newFeedbackRequestId: vi.fn(),
}))
vi.mock('../../../api/feedback', async importOriginal => {
  const actual = await importOriginal<typeof import('../../../api/feedback')>()
  return {...actual, ...mocks}
})

const ticketId = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'
const ownerId = '11111111-1111-1111-1111-111111111111'
const adminId = '22222222-2222-2222-2222-222222222222'
const openTicket: FeedbackTicket = {
  ticketId, ownerId, subject: '无法查看自选列表', category: 'BUG', status: 'OPEN', revision: 1,
  createdAt: '2026-09-30T00:00:00Z', updatedAt: '2026-09-30T00:00:00Z', closedAt: null,
}
const acceptedTicket: FeedbackTicket = {
  ...openTicket, ticketId: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', subject: '已受理的反馈', status: 'ACCEPTED', revision: 2,
}
const closedTicket: FeedbackTicket = {
  ...openTicket, ticketId: 'cccccccc-cccc-cccc-cccc-cccccccccccc', subject: '已关闭的反馈', status: 'CLOSED', revision: 3,
  closedAt: '2026-09-30T03:00:00Z',
}
const otherTicket: FeedbackTicket = {
  ...openTicket, ticketId: 'dddddddd-dddd-dddd-dddd-dddddddddddd', ownerId: 'other-owner', subject: '另一位用户的反馈',
}
const firstMessage: FeedbackMessage = {
  messageId: 'm1', ticketId, authorId: ownerId, authorRole: 'USER', body: '列表为空\n请检查', createdAt: '2026-09-30T00:00:00Z',
}
const adminMessage: FeedbackMessage = {
  messageId: 'm2', ticketId, authorId: adminId, authorRole: 'ADMIN', body: '已定位，正在修复', createdAt: '2026-09-30T02:00:00Z',
}
const createAction: FeedbackActionRecord = {
  actionId: 'x1', ticketId, actorId: ownerId, actorRole: 'USER', action: 'CREATE', fromStatus: null, toStatus: 'OPEN',
  traceId: 'trace-create-0001', requestId: 'req-create', createdAt: '2026-09-30T00:00:00Z',
}
const acceptAction: FeedbackActionRecord = {
  actionId: 'x2', ticketId, actorId: adminId, actorRole: 'ADMIN', action: 'ACCEPT', fromStatus: 'OPEN', toStatus: 'ACCEPTED',
  traceId: 'trace-accept-0001', requestId: 'req-accept', createdAt: '2026-09-30T01:00:00Z',
}
const replyAction: FeedbackActionRecord = {
  actionId: 'x3', ticketId, actorId: adminId, actorRole: 'ADMIN', action: 'REPLY', fromStatus: 'ACCEPTED', toStatus: 'REPLIED',
  traceId: 'trace-reply-0001', requestId: 'req-reply', createdAt: '2026-09-30T02:00:00Z',
}
const closeAction: FeedbackActionRecord = {
  actionId: 'x4', ticketId, actorId: adminId, actorRole: 'ADMIN', action: 'CLOSE', fromStatus: 'REPLIED', toStatus: 'CLOSED',
  traceId: 'trace-close-0001', requestId: 'req-close', createdAt: '2026-09-30T03:00:00Z',
}

const adminDetail = (
  overrides: Partial<FeedbackTicket> = {},
  actions: FeedbackActionRecord[] = [createAction],
  messages: FeedbackMessage[] = [firstMessage],
): AdminFeedbackDetail => ({ticket: {...openTicket, ...overrides}, messages, actions})

function profile(role: 'USER' | 'ADMIN' = 'ADMIN', userId = 'admin-1') {
  return {userId, email: 'admin@example.com', nickname: '管理员', role, status: 'ENABLED' as const, emailVerified: true, experimentAllowed: false, revision: 0}
}
function mountPage(role: 'USER' | 'ADMIN' = 'ADMIN', userId = 'admin-1') {
  const pinia = createPinia()
  const auth = useAuthStore(pinia)
  auth.profile = profile(role, userId)
  return {wrapper: mount(AdminFeedbackPage, {global: {plugins: [pinia]}}), auth}
}

let idCounter = 0
beforeEach(() => {
  vi.resetAllMocks()
  idCounter = 0
  mocks.newFeedbackRequestId.mockImplementation(() => `req-${++idCounter}`)
  mocks.listAdminFeedback.mockResolvedValue({items: [openTicket]})
  mocks.getAdminFeedback.mockResolvedValue(adminDetail())
})

it('lists all tickets, filters by status and opens detail with traceable action history', async () => {
  mocks.listAdminFeedback.mockImplementation((status?: string) => Promise.resolve({
    items: status === 'OPEN' ? [openTicket] : status === 'ACCEPTED' ? [acceptedTicket] : status === 'CLOSED' ? [closedTicket] : [openTicket, acceptedTicket, closedTicket],
  }))
  mocks.getAdminFeedback.mockResolvedValue(adminDetail(
    {ticketId: closedTicket.ticketId, subject: closedTicket.subject, status: 'CLOSED', revision: 3, closedAt: closedTicket.closedAt},
    [createAction, acceptAction, closeAction],
    [firstMessage, adminMessage],
  ))
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    expect(mocks.listAdminFeedback).toHaveBeenCalledTimes(1)
    expect(mocks.listAdminFeedback.mock.calls[0]).toEqual([''])
    expect(wrapper.text()).toContain('无法查看自选列表')
    expect(wrapper.text()).toContain(ownerId)
    expect(wrapper.text()).toContain('待受理')

    await wrapper.get('#admin-feedback-status').setValue('OPEN')
    await flushPromises()
    expect(mocks.listAdminFeedback).toHaveBeenLastCalledWith('OPEN')
    expect(wrapper.text()).toContain('无法查看自选列表')
    expect(wrapper.text()).not.toContain('已受理的反馈')

    await wrapper.get('#admin-feedback-status').setValue('CLOSED')
    await flushPromises()
    expect(mocks.listAdminFeedback).toHaveBeenLastCalledWith('CLOSED')
    expect(wrapper.text()).toContain('已关闭的反馈')
    expect(wrapper.text()).not.toContain('无法查看自选列表')

    await wrapper.get('.ticket-open').trigger('click')
    await flushPromises()
    expect(mocks.getAdminFeedback).toHaveBeenCalledWith(closedTicket.ticketId)
    expect(wrapper.text()).toContain('操作历史')
    expect(wrapper.text()).toContain('提交反馈')
    expect(wrapper.text()).toContain('受理')
    expect(wrapper.text()).toContain('关闭工单')
    expect(wrapper.text()).toContain('待受理 → 已受理')
    expect(wrapper.text()).toContain('已回复 → 已关闭')
    expect(wrapper.text()).toContain('trace-accept-0001')
    expect(wrapper.text()).toContain('trace-close-0001')
    expect(wrapper.text()).toContain(adminId)
    // 已关闭工单不再提供任何管理员操作。
    expect(wrapper.find('[data-action="ACCEPT"]').exists()).toBe(false)
    expect(wrapper.find('[data-action="REPLY"]').exists()).toBe(false)
    expect(wrapper.find('[data-action="CLOSE"]').exists()).toBe(false)
    expect(wrapper.find('#admin-feedback-reply').exists()).toBe(false)
    expect(wrapper.text()).toContain('管理员不可重新打开')
  } finally {
    wrapper.unmount()
  }
})

it('accepts, replies and closes a ticket with revisioned actions', async () => {
  mocks.actOnAdminFeedback
    .mockResolvedValueOnce(adminDetail({status: 'ACCEPTED', revision: 2}, [createAction, acceptAction]))
    .mockResolvedValueOnce(adminDetail({status: 'REPLIED', revision: 3}, [createAction, acceptAction, replyAction], [firstMessage, adminMessage]))
    .mockResolvedValueOnce(adminDetail({status: 'CLOSED', revision: 4, closedAt: '2026-09-30T03:00:00Z'}, [createAction, acceptAction, replyAction, closeAction], [firstMessage, adminMessage]))
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await wrapper.get('.ticket-open').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-action="ACCEPT"]').exists()).toBe(true)

    // 空回复在本地拦截。
    await wrapper.get('[data-action="REPLY"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnAdminFeedback).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('请填写回复内容。')

    await wrapper.get('[data-action="ACCEPT"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnAdminFeedback).toHaveBeenLastCalledWith(ticketId, {requestId: 'req-1', action: 'ACCEPT', expectedRevision: 1})
    expect(wrapper.text()).toContain('已受理该反馈。')
    expect(wrapper.find('[data-action="ACCEPT"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('操作历史')

    await wrapper.get('#admin-feedback-reply').setValue('已定位，正在修复')
    await wrapper.get('[data-action="REPLY"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnAdminFeedback).toHaveBeenLastCalledWith(ticketId, {requestId: 'req-2', action: 'REPLY', body: '已定位，正在修复', expectedRevision: 2})
    expect(wrapper.text()).toContain('回复已发送。')
    expect(wrapper.text()).toContain('已定位，正在修复')
    expect(wrapper.text()).toContain('已回复')
    expect((wrapper.get('#admin-feedback-reply').element as HTMLTextAreaElement).value).toBe('')

    await wrapper.get('[data-action="CLOSE"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnAdminFeedback).toHaveBeenLastCalledWith(ticketId, {requestId: 'req-3', action: 'CLOSE', expectedRevision: 3})
    expect(wrapper.text()).toContain('工单已关闭。')
    expect(wrapper.find('#admin-feedback-reply').exists()).toBe(false)
    expect(wrapper.find('[data-action="ACCEPT"]').exists()).toBe(false)
    expect(wrapper.find('[data-action="REPLY"]').exists()).toBe(false)
    expect(wrapper.find('[data-action="CLOSE"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('管理员不可重新打开')
    expect(mocks.actOnAdminFeedback).toHaveBeenCalledTimes(3)
  } finally {
    wrapper.unmount()
  }
})

it('refreshes the latest state after revision or status conflicts', async () => {
  mocks.getAdminFeedback
    .mockResolvedValueOnce(adminDetail())
    .mockResolvedValueOnce(adminDetail({status: 'ACCEPTED', revision: 2}, [createAction, acceptAction]))
    .mockResolvedValueOnce(adminDetail({status: 'CLOSED', revision: 3, closedAt: '2026-09-30T03:00:00Z'}, [createAction, acceptAction, closeAction]))
  mocks.actOnAdminFeedback
    .mockRejectedValueOnce(new ApiError('FEEDBACK_REVISION_CONFLICT', '工单已被更新，请刷新后重试', 409))
    .mockRejectedValueOnce(new ApiError('FEEDBACK_STATUS_INVALID', '当前工单状态不支持该操作', 422))
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await wrapper.get('.ticket-open').trigger('click')
    await flushPromises()

    await wrapper.get('[data-action="ACCEPT"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('工单已被更新，已刷新最新状态，请确认后重试。')
    expect(wrapper.text()).toContain('已受理')
    expect(wrapper.find('[data-action="ACCEPT"]').exists()).toBe(false)

    // 另一个管理员已关闭：CLOSE 返回 422 后同样刷新，且关闭按钮消失。
    await wrapper.get('[data-action="CLOSE"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('当前工单状态不支持该操作，已刷新最新状态。')
    expect(wrapper.find('[data-action="CLOSE"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('管理员不可重新打开')
    expect(mocks.getAdminFeedback).toHaveBeenCalledTimes(3)
    expect(mocks.actOnAdminFeedback).toHaveBeenCalledTimes(2)
    expect(mocks.newFeedbackRequestId).toHaveBeenCalledTimes(2)
  } finally {
    wrapper.unmount()
  }
})

it('reuses the requestId after an interrupted response and drops it after a definite rejection', async () => {
  mocks.actOnAdminFeedback
    .mockRejectedValueOnce(new ApiError('NETWORK_UNAVAILABLE', '连接失败，请稍后重试', 0))
    .mockResolvedValueOnce(adminDetail({status: 'ACCEPTED', revision: 2}, [createAction, acceptAction]))
    .mockRejectedValueOnce(new ApiError('FEEDBACK_INPUT_INVALID', '回复内容包含不允许的控制字符', 422))
    .mockResolvedValueOnce(adminDetail({status: 'REPLIED', revision: 3}, [createAction, acceptAction, replyAction], [firstMessage, adminMessage]))
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await wrapper.get('.ticket-open').trigger('click')
    await flushPromises()

    await wrapper.get('[data-action="ACCEPT"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('连接失败，请稍后重试')
    expect(wrapper.text()).toContain('沿用原请求编号')
    // 同一动作内容不变：沿用 req-1。
    await wrapper.get('[data-action="ACCEPT"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnAdminFeedback.mock.calls[0]![1]).toEqual({requestId: 'req-1', action: 'ACCEPT', expectedRevision: 1})
    expect(mocks.actOnAdminFeedback.mock.calls[1]![1]).toEqual({requestId: 'req-1', action: 'ACCEPT', expectedRevision: 1})
    expect(wrapper.text()).toContain('已受理该反馈。')

    // 明确 422：清除待确认编号；同内容重试使用新编号 req-2 之后的新编号。
    await wrapper.get('#admin-feedback-reply').setValue('非法内容')
    await wrapper.get('[data-action="REPLY"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('回复内容包含不允许的控制字符')
    const rejectedId = (mocks.actOnAdminFeedback.mock.calls[2]![1] as {requestId: string}).requestId
    await wrapper.get('[data-action="REPLY"]').trigger('click')
    await flushPromises()
    const retried = (mocks.actOnAdminFeedback.mock.calls[3]![1] as {requestId: string}).requestId
    expect(rejectedId).not.toBe(retried)
    expect(retried).toBe('req-3')
    expect(wrapper.text()).toContain('回复已发送。')
    expect(mocks.actOnAdminFeedback).toHaveBeenCalledTimes(4)
    expect(mocks.newFeedbackRequestId).toHaveBeenCalledTimes(3)
  } finally {
    wrapper.unmount()
  }
})

it('denies non-admin profiles and API 403 without loading feedback data', async () => {
  const denied = mountPage('USER')
  try {
    await flushPromises()
    expect(denied.wrapper.text()).toContain('仅管理员可以访问反馈管理。')
    expect(denied.wrapper.text()).not.toContain('反馈列表')
    expect(mocks.listAdminFeedback).not.toHaveBeenCalled()
  } finally {
    denied.wrapper.unmount()
  }

  mocks.listAdminFeedback.mockRejectedValueOnce(new ApiError('ACCESS_DENIED', '没有执行该操作的权限', 403))
  const apiDenied = mountPage()
  try {
    await flushPromises()
    expect(apiDenied.wrapper.text()).toContain('仅管理员可以访问反馈管理。')
    expect(mocks.listAdminFeedback).toHaveBeenCalledTimes(1)
  } finally {
    apiDenied.wrapper.unmount()
  }
})

it('shows empty, loading and load-failure states with a working retry', async () => {
  mocks.listAdminFeedback.mockResolvedValueOnce({items: []})
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    expect(wrapper.text()).toContain('当前筛选条件下暂无反馈工单。')

    mocks.listAdminFeedback.mockRejectedValueOnce(new ApiError('INTERNAL_ERROR', '服务暂时不可用', 500))
    await wrapper.get('.section-head button').trigger('click')
    await flushPromises()
    expect(wrapper.find('.list-error').exists()).toBe(true)
    expect(wrapper.text()).toContain('服务暂不可用，请稍后重试。')

    mocks.listAdminFeedback.mockResolvedValueOnce({items: [openTicket]})
    await wrapper.get('.list-error button').trigger('click')
    await flushPromises()
    expect(wrapper.find('.list-error').exists()).toBe(false)
    expect(wrapper.text()).toContain('无法查看自选列表')
  } finally {
    wrapper.unmount()
  }
})

it('shows a loading state while the first list request is pending', async () => {
  let resolveList!: (value: {items: FeedbackTicket[]}) => void
  mocks.listAdminFeedback.mockImplementationOnce(() => new Promise(resolve => { resolveList = resolve }))
  const {wrapper} = mountPage()
  try {
    expect(wrapper.text()).toContain('正在加载反馈列表…')
    resolveList({items: [openTicket]})
    await flushPromises()
    expect(wrapper.text()).toContain('无法查看自选列表')
    expect(wrapper.text()).not.toContain('正在加载反馈列表…')
  } finally {
    wrapper.unmount()
  }
})

it('handles 401 login expiry and not-found detail without keeping stale state', async () => {
  mocks.listAdminFeedback.mockRejectedValueOnce(new ApiError('AUTH_REQUIRED', '请先登录', 401))
  const expired = mountPage()
  try {
    await flushPromises()
    expect(expired.wrapper.text()).toContain('请先登录后再使用反馈功能。')
  } finally {
    expired.wrapper.unmount()
  }

  mocks.getAdminFeedback.mockRejectedValueOnce(new ApiError('FEEDBACK_NOT_FOUND', '反馈工单不存在', 404))
  const missing = mountPage()
  try {
    await flushPromises()
    await missing.wrapper.get('.ticket-open').trigger('click')
    await flushPromises()
    expect(missing.wrapper.text()).toContain('该反馈工单不存在或不属于当前账号。')
    expect(missing.wrapper.find('.ticket-detail .ticket-head').exists()).toBe(false)
    // expired 页面 1 次 + missing 页面初始与 404 后刷新各 1 次。
    expect(mocks.listAdminFeedback).toHaveBeenCalledTimes(3)
  } finally {
    missing.wrapper.unmount()
  }
})

it('clears data and reloads for a new admin, then blocks a non-admin session', async () => {
  mocks.listAdminFeedback.mockResolvedValueOnce({items: [openTicket]}).mockResolvedValueOnce({items: [otherTicket]})
  const {wrapper, auth} = mountPage()
  try {
    await flushPromises()
    await wrapper.get('.ticket-open').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('列表为空')

    auth.profile = profile('ADMIN', 'admin-2')
    await flushPromises()
    expect(wrapper.text()).not.toContain('无法查看自选列表')
    expect(wrapper.text()).not.toContain('列表为空')
    expect(wrapper.text()).toContain('另一位用户的反馈')
    expect(mocks.listAdminFeedback).toHaveBeenCalledTimes(2)
    expect(mocks.getAdminFeedback).toHaveBeenCalledTimes(1)

    auth.profile = profile('USER', 'user-x')
    await flushPromises()
    expect(wrapper.text()).toContain('仅管理员可以访问反馈管理。')
    expect(wrapper.text()).not.toContain('另一位用户的反馈')
    expect(mocks.listAdminFeedback).toHaveBeenCalledTimes(2)
  } finally {
    wrapper.unmount()
  }
})
