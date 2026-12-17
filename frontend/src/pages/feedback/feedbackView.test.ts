import {expect, it, vi} from 'vitest'
import {ApiError} from '../../api/auth'
import {
  clearPendingRequest, codePointLength, containsDisallowedControl, describeFeedbackError, formatFeedbackTime,
  isDefinitiveFailure, pendingKey, reserveRequestId, validateCreateForm, validateReplyBody,
} from './feedbackView'

it('counts code points and detects disallowed control characters', () => {
  expect(codePointLength('汉字😀abc')).toBe(6)
  expect(codePointLength('')).toBe(0)
  expect(containsDisallowedControl('正常文本')).toBe(false)
  expect(containsDisallowedControl('第一行\n第二行', true)).toBe(false)
  // 主题（不允许换行）与正文（仅允许 \n）对控制字符的差异。
  expect(containsDisallowedControl('第一行\n第二行')).toBe(true)
  for (const bad of ['含\r回车', '含\t制表', '含\u0000', '含\u001b', '含\u007f', '含\u0085']) {
    expect(containsDisallowedControl(bad, true), bad).toBe(true)
  }
  expect(containsDisallowedControl('全角空格\u00a0允许', true)).toBe(false)
})

it('validates the create form before calling the server', () => {
  expect(validateCreateForm({subject: '无法查看自选列表', category: 'BUG', body: '列表为空\n请检查'})).toEqual([])
  expect(validateCreateForm({subject: '  ', category: 'BUG', body: '正文'})).toEqual(['请填写反馈主题。'])
  expect(validateCreateForm({subject: '问'.repeat(120), category: 'BUG', body: '文'.repeat(2000)})).toEqual([])
  expect(validateCreateForm({subject: '问'.repeat(121), category: 'BUG', body: '正文'})).toEqual(['反馈主题最多 120 个字符。'])
  expect(validateCreateForm({subject: '主题\n第二行', category: 'BUG', body: '正文'})).toEqual(['反馈主题不能包含控制字符或换行。'])
  expect(validateCreateForm({subject: '主题', category: 'UNKNOWN', body: '正文'})).toEqual(['请选择反馈分类。'])
  expect(validateCreateForm({subject: '主题', category: 'BUG', body: '   '})).toEqual(['请填写详细描述。'])
  expect(validateCreateForm({subject: '主题', category: 'BUG', body: '文'.repeat(2001)})).toEqual(['详细描述最多 2000 个字符。'])
  expect(validateCreateForm({subject: '主题', category: 'BUG', body: '正文\r回车'})).toEqual(['详细描述可含换行，但不能包含其他控制字符。'])
  expect(validateCreateForm({subject: '', category: 'UNKNOWN', body: ''})).toEqual(['请填写反馈主题。', '请选择反馈分类。', '请填写详细描述。'])
})

it('validates reply bodies and keeps non-empty multiline replies valid', () => {
  expect(validateReplyBody('补充说明')).toBe('')
  expect(validateReplyBody('第一行\n第二行')).toBe('')
  expect(validateReplyBody('回'.repeat(2000))).toBe('')
  expect(validateReplyBody('')).toBe('请填写回复内容。')
  expect(validateReplyBody('   ')).toBe('请填写回复内容。')
  expect(validateReplyBody('回'.repeat(2001))).toBe('回复最多 2000 个字符。')
  expect(validateReplyBody('含\r回车')).toBe('回复可含换行，但不能包含其他控制字符。')
})

it('formats timestamps defensively', () => {
  expect(formatFeedbackTime(null)).toBe('—')
  expect(formatFeedbackTime(undefined)).toBe('—')
  expect(formatFeedbackTime('')).toBe('—')
  expect(formatFeedbackTime('not-a-date')).toBe('—')
  const text = formatFeedbackTime('2026-09-30T00:00:00Z')
  expect(text).not.toBe('—')
  expect(text).toContain('2026')
})

it('classifies definitive rejections versus unknown outcomes', () => {
  expect(isDefinitiveFailure(new ApiError('FEEDBACK_REVISION_CONFLICT', '冲突', 409))).toBe(true)
  expect(isDefinitiveFailure(new ApiError('FEEDBACK_INPUT_INVALID', '非法', 422))).toBe(true)
  expect(isDefinitiveFailure(new ApiError('AUTH_REQUIRED', '未登录', 401))).toBe(true)
  expect(isDefinitiveFailure(new ApiError('NETWORK_UNAVAILABLE', '连接失败', 0))).toBe(false)
  expect(isDefinitiveFailure(new ApiError('INTERNAL_ERROR', '服务异常', 500))).toBe(false)
  expect(isDefinitiveFailure(new Error('boom'))).toBe(false)
  expect(isDefinitiveFailure('boom')).toBe(false)
})

it('maps API and transport errors to non-sensitive Chinese messages', () => {
  expect(describeFeedbackError(new ApiError('AUTH_REQUIRED', '请先登录', 401))).toContain('请先登录')
  expect(describeFeedbackError(new ApiError('ACCESS_DENIED', '没有权限', 403))).toBe('没有执行该操作的权限。')
  expect(describeFeedbackError(new ApiError('ACCESS_DENIED', '没有权限', 403), 'admin')).toBe('仅管理员可以访问反馈管理。')
  expect(describeFeedbackError(new ApiError('FEEDBACK_NOT_FOUND', '不存在', 404))).toBe('该反馈工单不存在或不属于当前账号。')
  expect(describeFeedbackError(new ApiError('FEEDBACK_REVISION_CONFLICT', '冲突', 409))).toContain('工单已被更新')
  expect(describeFeedbackError(new ApiError('FEEDBACK_STATUS_INVALID', '非法', 422))).toContain('当前工单状态不支持该操作')
  expect(describeFeedbackError(new ApiError('FEEDBACK_REQUEST_CONFLICT', '冲突', 409))).toContain('请求编号')
  expect(describeFeedbackError(new ApiError('PAYLOAD_TOO_LARGE', '过大', 413))).toContain('内容过长')
  expect(describeFeedbackError(new ApiError('INTERNAL_ERROR', '服务异常', 500))).toBe('服务暂不可用，请稍后重试。')
  expect(describeFeedbackError(new ApiError('VALIDATION_FAILED', '请求格式不正确', 400))).toBe('请求格式不正确')
  expect(describeFeedbackError(new ApiError('UNKNOWN', '', 418))).toBe('操作未完成，请稍后重试。')
  expect(describeFeedbackError(new Error('连接中断'))).toBe('连接中断')
  expect(describeFeedbackError('boom')).toBe('操作暂未完成，请稍后重试。')
})

it('reserves and clears request ids only for unchanged retries', () => {
  const key = pendingKey('ticket-1', 'REPLY')
  expect(key).toBe('ticket-1:REPLY')
  const nextId = vi.fn(() => 'generated-1')
  const first = reserveRequestId({}, key, '补充说明', nextId)
  expect(first.requestId).toBe('generated-1')
  expect(first.pending[key]).toEqual({requestId: 'generated-1', body: '补充说明'})
  expect(nextId).toHaveBeenCalledTimes(1)
  // 内容不变：沿用原 requestId，不再生成新编号。
  const replay = reserveRequestId(first.pending, key, '补充说明', nextId)
  expect(replay.requestId).toBe('generated-1')
  expect(nextId).toHaveBeenCalledTimes(1)
  // 内容变化：生成新编号，避免旧请求结果被幂等返回。
  const changedId = vi.fn(() => 'generated-2')
  const changed = reserveRequestId(first.pending, key, '换了内容', changedId)
  expect(changed.requestId).toBe('generated-2')
  expect(changedId).toHaveBeenCalledTimes(1)
  expect(changed.pending[key]).toEqual({requestId: 'generated-2', body: '换了内容'})
  // 不同动作互不影响。
  const otherKey = pendingKey('ticket-1', 'CLOSE')
  const other = reserveRequestId(changed.pending, otherKey, undefined, vi.fn(() => 'generated-3'))
  expect(other.requestId).toBe('generated-3')
  // 清除仅匹配原 requestId；不匹配时保留。
  expect(clearPendingRequest(changed.pending, key, 'stale')).toBe(changed.pending)
  const cleared = clearPendingRequest(other.pending, key, 'generated-2')
  expect(cleared[key]).toBeUndefined()
  expect(cleared[otherKey]).toEqual({requestId: 'generated-3', body: undefined})
})
