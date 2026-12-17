import {ApiError} from '../../api/auth'
import {FEEDBACK_CATEGORY_OPTIONS} from '../../api/feedback'

/** G 批 36 反馈页共用的纯校验、错误文案与时间格式化；不读取或拼接任何服务端敏感字段。 */
export interface PendingAction {requestId: string;body?: string}

export function codePointLength(value: string): number {
  return Array.from(value).length
}

/** 与后端一致：主题禁止所有控制字符；正文/回复允许换行（\n），拒绝其他控制字符。 */
export function containsDisallowedControl(value: string, allowNewline = false): boolean {
  for (const char of value) {
    const code = char.codePointAt(0) || 0
    const control = code <= 0x1f || (code >= 0x7f && code <= 0x9f)
    if (control && !(allowNewline && char === '\n')) return true
  }
  return false
}

export function validateCreateForm(input: {subject: string;category: string;body: string}): string[] {
  const problems: string[] = []
  const subject = input.subject.trim()
  const body = input.body.trim()
  if (!subject) problems.push('请填写反馈主题。')
  else if (codePointLength(subject) > 120) problems.push('反馈主题最多 120 个字符。')
  else if (containsDisallowedControl(subject)) problems.push('反馈主题不能包含控制字符或换行。')
  if (!FEEDBACK_CATEGORY_OPTIONS.some(option => option.value === input.category)) problems.push('请选择反馈分类。')
  if (!body) problems.push('请填写详细描述。')
  else if (codePointLength(body) > 2000) problems.push('详细描述最多 2000 个字符。')
  else if (containsDisallowedControl(body, true)) problems.push('详细描述可含换行，但不能包含其他控制字符。')
  return problems
}

export function validateReplyBody(body: string): string {
  const value = body.trim()
  if (!value) return '请填写回复内容。'
  if (codePointLength(value) > 2000) return '回复最多 2000 个字符。'
  if (containsDisallowedControl(value, true)) return '回复可含换行，但不能包含其他控制字符。'
  return ''
}

export function formatFeedbackTime(value: string | null | undefined): string {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return date.toLocaleString('zh-CN', {timeZone: 'Asia/Shanghai', hour12: false})
}

/** 仅 4xx 是明确拒绝（可清除待确认 requestId）；网络中断与 5xx 结果未知，需沿用原 requestId 重试。 */
export function isDefinitiveFailure(reason: unknown): boolean {
  return reason instanceof ApiError && reason.status >= 400 && reason.status < 500
}

export function pendingKey(ticketId: string, action: string): string {
  return ticketId + ':' + action
}

/** 内容不变的重试沿用原 requestId；内容变化则生成新编号，避免旧结果被幂等返回。 */
export function reserveRequestId(
  pending: Record<string, PendingAction>,
  key: string,
  body: string | undefined,
  nextId: () => string,
): {requestId: string;pending: Record<string, PendingAction>} {
  const existing = pending[key]
  if (existing && existing.body === body) return {requestId: existing.requestId, pending}
  const requestId = nextId()
  return {requestId, pending: {...pending, [key]: {requestId, body}}}
}

export function clearPendingRequest(
  pending: Record<string, PendingAction>,
  key: string,
  requestId: string,
): Record<string, PendingAction> {
  if (pending[key]?.requestId !== requestId) return pending
  const next = {...pending}
  delete next[key]
  return next
}

export function describeFeedbackError(reason: unknown, context: 'user' | 'admin' = 'user'): string {
  if (reason instanceof ApiError) {
    if (reason.status === 401 || reason.code === 'AUTH_REQUIRED') return '请先登录后再使用反馈功能。'
    if (reason.status === 403 || reason.code === 'ACCESS_DENIED') {
      return context === 'admin' ? '仅管理员可以访问反馈管理。' : '没有执行该操作的权限。'
    }
    if (reason.status === 404 || reason.code === 'FEEDBACK_NOT_FOUND') return '该反馈工单不存在或不属于当前账号。'
    if (reason.code === 'FEEDBACK_REVISION_CONFLICT') return '工单已被更新，请刷新最新状态后重试。'
    if (reason.code === 'FEEDBACK_STATUS_INVALID') return '当前工单状态不支持该操作，请查看最新状态。'
    if (reason.code === 'FEEDBACK_REQUEST_CONFLICT') return '请求编号已用于其他反馈操作，请重新提交。'
    if (reason.code === 'PAYLOAD_TOO_LARGE' || reason.status === 413) return '内容过长，请精简后重试。'
    if (reason.status >= 500) return '服务暂不可用，请稍后重试。'
    return reason.message || '操作未完成，请稍后重试。'
  }
  return reason instanceof Error ? reason.message : '操作暂未完成，请稍后重试。'
}
