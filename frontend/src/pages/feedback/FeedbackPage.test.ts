import {flushPromises, mount} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {beforeEach, expect, it, vi} from 'vitest'
import {ApiError} from '../../api/auth'
import type {FeedbackDetail, FeedbackMessage, FeedbackTicket} from '../../api/feedback'
import {useAuthStore} from '../../stores/auth'
import FeedbackPage from './FeedbackPage.vue'

const mocks = vi.hoisted(() => ({
  listMyFeedback: vi.fn(),
  getMyFeedback: vi.fn(),
  createFeedback: vi.fn(),
  actOnMyFeedback: vi.fn(),
  newFeedbackRequestId: vi.fn(),
}))
vi.mock('../../api/feedback', async importOriginal => {
  const actual = await importOriginal<typeof import('../../api/feedback')>()
  return {...actual, ...mocks}
})

const ticketId = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'
const ownerId = '11111111-1111-1111-1111-111111111111'
const baseTicket: FeedbackTicket = {
  ticketId, ownerId, subject: '无法查看自选列表', category: 'BUG', status: 'OPEN', revision: 1,
  createdAt: '2026-09-30T00:00:00Z', updatedAt: '2026-09-30T00:00:00Z', closedAt: null,
}
const otherTicket: FeedbackTicket = {
  ...baseTicket, ticketId: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', ownerId: 'other-owner', subject: '另一位用户的反馈',
}
const firstMessage: FeedbackMessage = {
  messageId: 'm1', ticketId, authorId: ownerId, authorRole: 'USER', body: '列表为空\n请检查', createdAt: '2026-09-30T00:00:00Z',
}
const adminMessage: FeedbackMessage = {
  messageId: 'm2', ticketId, authorId: 'admin-1', authorRole: 'ADMIN', body: '已定位，正在修复', createdAt: '2026-09-30T01:00:00Z',
}
const detail = (overrides: Partial<FeedbackTicket> = {}, messages: FeedbackMessage[] = [firstMessage]): FeedbackDetail => ({
  ticket: {...baseTicket, ...overrides},
  messages,
})

function profile(role: 'USER' | 'ADMIN' = 'USER', userId = 'owner-1') {
  return {userId, email: 'owner@example.com', nickname: '测试', role, status: 'ENABLED' as const, emailVerified: true, experimentAllowed: false, revision: 0}
}
function mountPage(role: 'USER' | 'ADMIN' = 'USER', userId = 'owner-1') {
  const pinia = createPinia()
  const auth = useAuthStore(pinia)
  auth.profile = profile(role, userId)
  return {wrapper: mount(FeedbackPage, {global: {plugins: [pinia]}}), auth}
}

let idCounter = 0
beforeEach(() => {
  vi.resetAllMocks()
  idCounter = 0
  mocks.newFeedbackRequestId.mockImplementation(() => `req-${++idCounter}`)
  mocks.listMyFeedback.mockResolvedValue({items: [baseTicket]})
  mocks.getMyFeedback.mockResolvedValue(detail())
})

it('lists only own tickets and opens the ticket detail with messages', async () => {
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    expect(mocks.listMyFeedback).toHaveBeenCalledTimes(1)
    expect(mocks.listMyFeedback.mock.calls[0]).toEqual([])
    expect(wrapper.text()).toContain('无法查看自选列表')
    expect(wrapper.text()).toContain('功能异常')
    expect(wrapper.text()).toContain('待受理')
    expect(wrapper.text()).toContain('我的反馈')
    await wrapper.get('.ticket-open').trigger('click')
    await flushPromises()
    expect(mocks.getMyFeedback).toHaveBeenCalledWith(ticketId)
    expect(wrapper.text()).toContain('列表为空')
    expect(wrapper.text()).toContain('请检查')
    expect(wrapper.find('.ticket-detail [data-action="REPLY"]').exists()).toBe(true)
    expect(wrapper.find('.ticket-detail [data-action="CLOSE"]').exists()).toBe(true)
    // 用户详情不展示管理员操作历史。
    expect(wrapper.text()).not.toContain('操作历史')
    expect(wrapper.text()).not.toContain('追踪编号')
  } finally {
    wrapper.unmount()
  }
})

it('blocks invalid create input locally before calling the server', async () => {
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await wrapper.get('.create-form').trigger('submit')
    await flushPromises()
    expect(mocks.createFeedback).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('请填写反馈主题。')
    expect(wrapper.text()).toContain('请填写详细描述。')
    // 超过 2000 字的正文在本地拦截，不发请求。
    await wrapper.get('#feedback-subject').setValue('主题')
    await wrapper.get('#feedback-body').setValue('文'.repeat(2001))
    await wrapper.get('.create-form').trigger('submit')
    await flushPromises()
    expect(mocks.createFeedback).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('详细描述最多 2000 个字符。')
    // 含非法控制字符（非换行；textarea 会把 \r 规范化为 \n，因此用 \u0001 验证）也在本地拦截。
    await wrapper.get('#feedback-body').setValue('正文\u0001控制')
    await wrapper.get('.create-form').trigger('submit')
    await flushPromises()
    expect(mocks.createFeedback).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('详细描述可含换行，但不能包含其他控制字符。')
  } finally {
    wrapper.unmount()
  }
})

it('submits feedback with a requestId and reuses it after an interrupted response', async () => {
  mocks.createFeedback
    .mockRejectedValueOnce(new ApiError('NETWORK_UNAVAILABLE', '连接失败，请稍后重试', 0))
    .mockResolvedValueOnce(detail({category: 'DATA'}))
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await wrapper.get('#feedback-subject').setValue('  无法查看自选列表  ')
    await wrapper.get('#feedback-category').setValue('DATA')
    await wrapper.get('#feedback-body').setValue('列表为空\n请检查')
    await wrapper.get('.create-form').trigger('submit')
    await flushPromises()
    expect(mocks.createFeedback).toHaveBeenCalledTimes(1)
    expect(mocks.createFeedback.mock.calls[0]![0]).toEqual({
      requestId: 'req-1', subject: '无法查看自选列表', category: 'DATA', body: '列表为空\n请检查',
    })
    expect(wrapper.text()).toContain('连接失败，请稍后重试')
    expect(wrapper.text()).toContain('沿用原请求编号')

    // 内容不变再次提交：沿用 req-1，不生成新编号。
    await wrapper.get('.create-form').trigger('submit')
    await flushPromises()
    expect(mocks.createFeedback).toHaveBeenCalledTimes(2)
    expect(mocks.createFeedback.mock.calls[1]![0]).toEqual({
      requestId: 'req-1', subject: '无法查看自选列表', category: 'DATA', body: '列表为空\n请检查',
    })
    expect(mocks.newFeedbackRequestId).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('反馈已提交，等待管理员受理。')
    expect((wrapper.get('#feedback-subject').element as HTMLInputElement).value).toBe('')
    expect((wrapper.get('#feedback-body').element as HTMLTextAreaElement).value).toBe('')
    // 新建工单直接展示，并刷新列表。
    expect(mocks.listMyFeedback).toHaveBeenCalledTimes(2)
    expect(wrapper.find('.ticket-detail .ticket-head h3').text()).toBe('无法查看自选列表')
  } finally {
    wrapper.unmount()
  }
})

it('drops the pending requestId after a definite rejection and generates a new one', async () => {
  mocks.createFeedback
    .mockRejectedValueOnce(new ApiError('FEEDBACK_INPUT_INVALID', '反馈分类不正确', 422))
    .mockResolvedValueOnce(detail())
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await wrapper.get('#feedback-subject').setValue('主题')
    await wrapper.get('#feedback-body').setValue('正文')
    await wrapper.get('.create-form').trigger('submit')
    await flushPromises()
    expect(wrapper.text()).toContain('反馈分类不正确')
    expect(wrapper.text()).not.toContain('沿用原请求编号')
    await wrapper.get('.create-form').trigger('submit')
    await flushPromises()
    expect(mocks.createFeedback).toHaveBeenCalledTimes(2)
    expect(mocks.createFeedback.mock.calls[0]![0]).toMatchObject({requestId: 'req-1'})
    expect(mocks.createFeedback.mock.calls[1]![0]).toMatchObject({requestId: 'req-2'})
    expect(mocks.newFeedbackRequestId).toHaveBeenCalledTimes(2)
  } finally {
    wrapper.unmount()
  }
})

it('replies, closes and reopens using expectedRevision and hides the reply form when closed', async () => {
  mocks.actOnMyFeedback
    .mockResolvedValueOnce(detail({revision: 2}, [firstMessage, {...firstMessage, messageId: 'm2', body: '补充说明'}]))
    .mockResolvedValueOnce(detail({status: 'CLOSED', revision: 3, closedAt: '2026-09-30T02:00:00Z'}, [firstMessage, {...firstMessage, messageId: 'm2', body: '补充说明'}]))
    .mockResolvedValueOnce(detail({status: 'OPEN', revision: 4}, [firstMessage]))
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await wrapper.get('.ticket-open').trigger('click')
    await flushPromises()

    // 空回复在本地拦截。
    await wrapper.get('[data-action="REPLY"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnMyFeedback).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('请填写回复内容。')

    await wrapper.get('#feedback-reply').setValue('补充说明')
    await wrapper.get('[data-action="REPLY"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnMyFeedback).toHaveBeenLastCalledWith(ticketId, {requestId: 'req-1', action: 'REPLY', body: '补充说明', expectedRevision: 1})
    expect(wrapper.text()).toContain('回复已提交。')
    expect(wrapper.text()).toContain('补充说明')
    expect((wrapper.get('#feedback-reply').element as HTMLTextAreaElement).value).toBe('')

    await wrapper.get('[data-action="CLOSE"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnMyFeedback).toHaveBeenLastCalledWith(ticketId, {requestId: 'req-2', action: 'CLOSE', expectedRevision: 2})
    expect(wrapper.find('#feedback-reply').exists()).toBe(false)
    expect(wrapper.find('[data-action="REPLY"]').exists()).toBe(false)
    expect(wrapper.find('[data-action="CLOSE"]').exists()).toBe(false)
    expect(wrapper.find('[data-action="REOPEN"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('已关闭')
    expect(wrapper.text()).toContain('关闭时间')

    await wrapper.get('[data-action="REOPEN"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnMyFeedback).toHaveBeenLastCalledWith(ticketId, {requestId: 'req-3', action: 'REOPEN', expectedRevision: 3})
    expect(wrapper.find('#feedback-reply').exists()).toBe(true)
    expect(wrapper.text()).toContain('工单已重新打开。')
    expect(mocks.actOnMyFeedback).toHaveBeenCalledTimes(3)
  } finally {
    wrapper.unmount()
  }
})

it('refreshes the latest ticket after a revision conflict and retries with a fresh revision and requestId', async () => {
  mocks.getMyFeedback
    .mockResolvedValueOnce(detail())
    .mockResolvedValueOnce(detail({status: 'ACCEPTED', revision: 2}, [firstMessage, adminMessage]))
  mocks.listMyFeedback
    .mockResolvedValueOnce({items: [baseTicket]})
    .mockResolvedValueOnce({items: [{...baseTicket, status: 'ACCEPTED', revision: 2}]})
  mocks.actOnMyFeedback
    .mockRejectedValueOnce(new ApiError('FEEDBACK_REVISION_CONFLICT', '工单已被更新，请刷新后重试', 409))
    .mockResolvedValueOnce(detail({status: 'OPEN', revision: 3}, [firstMessage, adminMessage]))
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    await wrapper.get('.ticket-open').trigger('click')
    await flushPromises()
    await wrapper.get('#feedback-reply').setValue('补充说明')
    await wrapper.get('[data-action="REPLY"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnMyFeedback).toHaveBeenCalledTimes(1)
    expect(mocks.getMyFeedback).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('已刷新最新状态')
    expect(wrapper.text()).toContain('已受理')
    expect(wrapper.text()).toContain('版本：2')

    await wrapper.get('[data-action="REPLY"]').trigger('click')
    await flushPromises()
    expect(mocks.actOnMyFeedback).toHaveBeenLastCalledWith(ticketId, {requestId: 'req-2', action: 'REPLY', body: '补充说明', expectedRevision: 2})
    expect(mocks.actOnMyFeedback).toHaveBeenCalledTimes(2)
  } finally {
    wrapper.unmount()
  }
})

it('shows empty, loading and load-failure states with a working retry', async () => {
  mocks.listMyFeedback.mockResolvedValueOnce({items: []})
  const {wrapper} = mountPage()
  try {
    await flushPromises()
    expect(wrapper.text()).toContain('暂无反馈记录，先在上方提交一条。')

    mocks.listMyFeedback.mockRejectedValueOnce(new ApiError('INTERNAL_ERROR', '服务暂时不可用', 500))
    await wrapper.get('.section-head button').trigger('click')
    await flushPromises()
    expect(wrapper.find('.list-error').exists()).toBe(true)
    expect(wrapper.text()).toContain('服务暂不可用，请稍后重试。')

    mocks.listMyFeedback.mockResolvedValueOnce({items: [baseTicket]})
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
  mocks.listMyFeedback.mockImplementationOnce(() => new Promise(resolve => { resolveList = resolve }))
  const {wrapper} = mountPage()
  try {
    expect(wrapper.text()).toContain('正在加载反馈列表…')
    resolveList({items: [baseTicket]})
    await flushPromises()
    expect(wrapper.text()).toContain('无法查看自选列表')
    expect(wrapper.text()).not.toContain('正在加载反馈列表…')
  } finally {
    wrapper.unmount()
  }
})

it('maps permission and not-found failures with explicit states', async () => {
  mocks.listMyFeedback.mockRejectedValueOnce(new ApiError('AUTH_REQUIRED', '请先登录', 401))
  const first = mountPage()
  try {
    await flushPromises()
    expect(first.wrapper.text()).toContain('请先登录后再使用反馈功能。')
  } finally {
    first.wrapper.unmount()
  }

  mocks.listMyFeedback.mockRejectedValueOnce(new ApiError('ACCESS_DENIED', '没有执行该操作的权限', 403))
  const second = mountPage()
  try {
    await flushPromises()
    expect(second.wrapper.text()).toContain('没有执行该操作的权限。')
  } finally {
    second.wrapper.unmount()
  }

  mocks.listMyFeedback.mockResolvedValue({items: [baseTicket]})
  mocks.getMyFeedback.mockRejectedValueOnce(new ApiError('FEEDBACK_NOT_FOUND', '反馈工单不存在或不属于当前账号', 404))
  const third = mountPage()
  try {
    await flushPromises()
    await third.wrapper.get('.ticket-open').trigger('click')
    await flushPromises()
    expect(third.wrapper.text()).toContain('该反馈工单不存在或不属于当前账号。')
    expect(third.wrapper.find('.ticket-detail .action-panel').exists()).toBe(false)
    // 404 后刷新列表；不保留旧详情。
    expect(third.wrapper.find('.ticket-detail .ticket-head').exists()).toBe(false)
  } finally {
    third.wrapper.unmount()
  }
})

it('clears the previous account data and reloads when the account changes', async () => {
  mocks.listMyFeedback.mockResolvedValueOnce({items: [baseTicket]}).mockResolvedValueOnce({items: [otherTicket]})
  const {wrapper, auth} = mountPage()
  try {
    await flushPromises()
    await wrapper.get('.ticket-open').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('列表为空')

    auth.profile = profile('USER', 'another-user')
    await flushPromises()
    expect(wrapper.text()).not.toContain('无法查看自选列表')
    expect(wrapper.text()).not.toContain('列表为空')
    expect(wrapper.text()).toContain('另一位用户的反馈')
    expect(mocks.listMyFeedback).toHaveBeenCalledTimes(2)
    expect(mocks.getMyFeedback).toHaveBeenCalledTimes(1)
  } finally {
    wrapper.unmount()
  }
})

it('ignores a stale list response that resolves after switching accounts', async () => {
  let resolveFirst!: (value: {items: FeedbackTicket[]}) => void
  mocks.listMyFeedback
    .mockImplementationOnce(() => new Promise(resolve => { resolveFirst = resolve }))
    .mockResolvedValueOnce({items: [otherTicket]})
  const {wrapper, auth} = mountPage()
  try {
    // 首账号请求尚未返回时切换账号；随后旧响应才到达。
    auth.profile = profile('USER', 'another-user')
    await flushPromises()
    resolveFirst({items: [baseTicket]})
    await flushPromises()
    expect(wrapper.text()).not.toContain('无法查看自选列表')
    expect(wrapper.text()).not.toContain('列表为空')
    expect(wrapper.text()).toContain('另一位用户的反馈')
  } finally {
    wrapper.unmount()
  }
})
