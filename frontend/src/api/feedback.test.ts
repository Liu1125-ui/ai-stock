import {beforeEach, expect, it, vi} from 'vitest'
import * as api from './feedback'
import {request} from './auth'

vi.mock('./auth', () => ({request: vi.fn(() => Promise.resolve(null))}))

beforeEach(() => vi.mocked(request).mockClear())

it('wraps user feedback endpoints with the documented methods and bodies', async () => {
  const create = {requestId: 'req-1', subject: '无法查看自选列表', category: 'BUG' as const, body: '列表为空'}
  await api.listMyFeedback()
  expect(request).toHaveBeenLastCalledWith('/feedback')
  await api.createFeedback(create)
  expect(request).toHaveBeenLastCalledWith('/feedback', 'POST', create)
  await api.getMyFeedback('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa')
  expect(request).toHaveBeenLastCalledWith('/feedback/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa')
  await api.actOnMyFeedback('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', {requestId: 'req-2', action: 'REPLY', body: '补充说明', expectedRevision: 1})
  expect(request).toHaveBeenLastCalledWith('/feedback/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/actions', 'POST',
    {requestId: 'req-2', action: 'REPLY', body: '补充说明', expectedRevision: 1})
  // CLOSE/REOPEN 不携带 body 字段，避免被服务端当作“非 REPLY 携带正文”。
  await api.actOnMyFeedback('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', {requestId: 'req-3', action: 'CLOSE', expectedRevision: 2})
  expect(request).toHaveBeenLastCalledWith('/feedback/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/actions', 'POST',
    {requestId: 'req-3', action: 'CLOSE', expectedRevision: 2})
  // 路径参数编码，不把任意字符拼进路径。
  await api.getMyFeedback('a/b c')
  expect(request).toHaveBeenLastCalledWith('/feedback/a%2Fb%20c')
})

it('wraps admin feedback endpoints with status filter, detail and actions', async () => {
  await api.listAdminFeedback()
  expect(request).toHaveBeenLastCalledWith('/admin/feedback')
  await api.listAdminFeedback('')
  expect(request).toHaveBeenLastCalledWith('/admin/feedback')
  await api.listAdminFeedback('OPEN')
  expect(request).toHaveBeenLastCalledWith('/admin/feedback?status=OPEN')
  await api.listAdminFeedback('CLOSED')
  expect(request).toHaveBeenLastCalledWith('/admin/feedback?status=CLOSED')
  await api.getAdminFeedback('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa')
  expect(request).toHaveBeenLastCalledWith('/admin/feedback/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa')
  await api.actOnAdminFeedback('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', {requestId: 'req-4', action: 'ACCEPT', expectedRevision: 1})
  expect(request).toHaveBeenLastCalledWith('/admin/feedback/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/actions', 'POST',
    {requestId: 'req-4', action: 'ACCEPT', expectedRevision: 1})
  await api.actOnAdminFeedback('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', {requestId: 'req-5', action: 'REPLY', body: '已处理', expectedRevision: 2})
  expect(request).toHaveBeenLastCalledWith('/admin/feedback/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/actions', 'POST',
    {requestId: 'req-5', action: 'REPLY', body: '已处理', expectedRevision: 2})
})

it('provides safe labels and category/status options', () => {
  expect(api.FEEDBACK_STATUS_OPTIONS.map(option => option.value)).toEqual(['OPEN', 'ACCEPTED', 'REPLIED', 'CLOSED'])
  expect(api.FEEDBACK_CATEGORY_OPTIONS.map(option => option.value)).toEqual(['BUG', 'SUGGESTION', 'DATA', 'ACCOUNT', 'OTHER'])
  expect(api.statusLabel('OPEN')).toBe('待受理')
  expect(api.statusLabel('ACCEPTED')).toBe('已受理')
  expect(api.statusLabel('REPLIED')).toBe('已回复')
  expect(api.statusLabel('CLOSED')).toBe('已关闭')
  expect(api.statusLabel('PENDING')).toBe('PENDING')
  expect(api.categoryLabel('BUG')).toBe('功能异常')
  expect(api.categoryLabel('SUGGESTION')).toBe('功能建议')
  expect(api.categoryLabel('DATA')).toBe('数据问题')
  expect(api.categoryLabel('ACCOUNT')).toBe('账号与权限')
  expect(api.categoryLabel('OTHER')).toBe('其他')
  expect(api.categoryLabel('UNKNOWN')).toBe('UNKNOWN')
  expect(api.actionLabel('CREATE')).toBe('提交反馈')
  expect(api.actionLabel('REPLY')).toBe('回复')
  expect(api.actionLabel('CLOSE')).toBe('关闭工单')
  expect(api.actionLabel('REOPEN')).toBe('重新反馈')
  expect(api.actionLabel('ACCEPT')).toBe('受理')
  expect(api.actionLabel('DELETE')).toBe('DELETE')
  expect(api.actorRoleLabel('USER')).toBe('用户')
  expect(api.actorRoleLabel('ADMIN')).toBe('管理员')
  expect(api.actorRoleLabel('ROOT')).toBe('ROOT')
})

it('generates distinct canonical UUID request identifiers', () => {
  const first = api.newFeedbackRequestId()
  const second = api.newFeedbackRequestId()
  expect(first).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/)
  expect(first).not.toBe(second)
})
