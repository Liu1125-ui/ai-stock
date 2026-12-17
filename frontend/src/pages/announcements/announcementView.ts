import {ApiError} from '../../api/auth'
import {ANNOUNCEMENT_CATEGORY_OPTIONS} from '../../api/announcements'

/** H 批 37 公告页共用的纯校验、错误文案、时间格式化与 requestId 复用；不读取或拼接任何服务端敏感字段。 */
export interface PendingRequest {requestId: string;fingerprint: string}

export const TITLE_MAX = 120
export const BODY_MAX = 4000

export function codePointLength(value: string): number {
  return Array.from(value).length
}

/** 与后端一致：标题禁止所有控制字符；正文允许换行（\n），拒绝其他控制字符。 */
export function containsDisallowedControl(value: string, allowNewline = false): boolean {
  for (const char of value) {
    const code = char.codePointAt(0) || 0
    const control = code <= 0x1f || (code >= 0x7f && code <= 0x9f)
    if (control && !(allowNewline && char === '\n')) return true
  }
  return false
}

export function validateAnnouncementForm(input: {title: string;body: string;category: string;pinned: boolean}): string[] {
  const problems: string[] = []
  const title = input.title.trim()
  const body = input.body.trim()
  if (!title) problems.push('请填写公告标题。')
  else if (codePointLength(title) > TITLE_MAX) problems.push('公告标题最多 120 个字符。')
  else if (containsDisallowedControl(title)) problems.push('公告标题不能包含控制字符或换行。')
  if (!ANNOUNCEMENT_CATEGORY_OPTIONS.some(option => option.value === input.category)) problems.push('请选择公告分类。')
  if (!body) problems.push('请填写公告正文。')
  else if (codePointLength(body) > BODY_MAX) problems.push('公告正文最多 4000 个字符。')
  else if (containsDisallowedControl(body, true)) problems.push('公告正文可含换行，但不能包含其他控制字符。')
  if (typeof input.pinned !== 'boolean') problems.push('请选择是否置顶。')
  return problems
}

export function formatAnnouncementTime(value: string | null | undefined): string {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return date.toLocaleString('zh-CN', {timeZone: 'Asia/Shanghai', hour12: false})
}

/** 仅 4xx 是明确拒绝（可清除待确认 requestId）；网络中断与 5xx 结果未知，需沿用原 requestId 重试。 */
export function isDefinitiveFailure(reason: unknown): boolean {
  return reason instanceof ApiError && reason.status >= 400 && reason.status < 500
}

export function pendingKey(scope: 'create' | 'update' | 'action', announcementId = '', action = ''): string {
  if (scope === 'create') return 'create'
  if (scope === 'update') return 'update:' + announcementId
  return 'action:' + announcementId + ':' + action
}

/**
 * 内容不变的重试沿用原 requestId；内容/expectedRevision/动作变化则生成新编号，避免旧结果被幂等返回。
 * fingerprint 为规范化请求内容的字符串（由调用方生成，仅本地使用，不发送到服务端）。
 */
export function reserveAnnouncementRequestId(
  pending: Record<string, PendingRequest>,
  key: string,
  fingerprint: string,
  nextId: () => string,
): {requestId: string;pending: Record<string, PendingRequest>} {
  const existing = pending[key]
  if (existing && existing.fingerprint === fingerprint) return {requestId: existing.requestId, pending}
  const requestId = nextId()
  return {requestId, pending: {...pending, [key]: {requestId, fingerprint}}}
}

export function clearPendingRequest(
  pending: Record<string, PendingRequest>,
  key: string,
  requestId: string,
): Record<string, PendingRequest> {
  if (pending[key]?.requestId !== requestId) return pending
  const next = {...pending}
  delete next[key]
  return next
}

export function formFingerprint(input: {title: string;body: string;category: string;pinned: boolean;expectedRevision?: number}): string {
  return JSON.stringify({
    title: input.title,
    body: input.body,
    category: input.category,
    pinned: input.pinned,
    expectedRevision: input.expectedRevision ?? null,
  })
}

export function describeAnnouncementError(reason: unknown, context: 'user' | 'admin' = 'user'): string {
  if (reason instanceof ApiError) {
    if (reason.status === 401 || reason.code === 'AUTH_REQUIRED') {
      return context === 'admin' ? '请先登录后再使用公告管理。' : '请先登录后再查看公告。'
    }
    if (reason.status === 403 || reason.code === 'ACCESS_DENIED') {
      return context === 'admin' ? '仅管理员可以访问公告管理。' : '没有执行该操作的权限。'
    }
    if (reason.status === 404 || reason.code === 'ANNOUNCEMENT_NOT_FOUND') return '该公告不存在或已被移除。'
    if (reason.code === 'ANNOUNCEMENT_REVISION_CONFLICT') return '公告已被更新，请刷新最新状态后重试。'
    if (reason.code === 'ANNOUNCEMENT_STATUS_INVALID') return '当前公告状态不支持该操作，请查看最新状态。'
    if (reason.code === 'ANNOUNCEMENT_REQUEST_CONFLICT') return '请求编号已用于其他公告操作，请重新提交。'
    if (reason.code === 'PAYLOAD_TOO_LARGE' || reason.status === 413) return '内容过长，请精简后重试。'
    if (reason.status >= 500) return '服务暂不可用，请稍后重试。'
    return reason.message || '操作未完成，请稍后重试。'
  }
  return reason instanceof Error ? reason.message : '操作暂未完成，请稍后重试。'
}
