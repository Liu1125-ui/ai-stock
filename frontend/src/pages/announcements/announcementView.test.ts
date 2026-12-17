import {describe, expect, it} from 'vitest'
import {ApiError} from '../../api/auth'
import {
  clearPendingRequest, codePointLength, containsDisallowedControl, describeAnnouncementError, formFingerprint,
  formatAnnouncementTime, isDefinitiveFailure, pendingKey, reserveAnnouncementRequestId, validateAnnouncementForm,
  type PendingRequest,
} from './announcementView'

describe('announcement form validation', () => {
  it('counts unicode code points and detects disallowed control characters', () => {
    expect(codePointLength('公告')).toBe(2)
    expect(codePointLength('📢')).toBe(1)
    expect(containsDisallowedControl('第一行\n第二行')).toBe(true)
    expect(containsDisallowedControl('第一行\n第二行', true)).toBe(false)
    for (const bad of ['制表\t', '回车\r', '空\u0000', '转义\u001b', '删除\u007f', 'C1\u0085']) {
      expect(containsDisallowedControl(bad, true)).toBe(true)
    }
    expect(containsDisallowedControl('普通正文 123 ABC')).toBe(false)
  })

  it('validates title, body, category and pinned before calling the server', () => {
    expect(validateAnnouncementForm({title: '系统维护通知', body: '第一行\n第二行', category: 'MAINTENANCE', pinned: true})).toEqual([])
    expect(validateAnnouncementForm({title: '   ', body: '  ', category: 'NOTICE', pinned: false})).toContain('请填写公告标题。')
    expect(validateAnnouncementForm({title: '   ', body: '  ', category: 'NOTICE', pinned: false})).toContain('请填写公告正文。')
    expect(validateAnnouncementForm({title: '公'.repeat(121), body: '正文', category: 'NOTICE', pinned: false})).toContain('公告标题最多 120 个字符。')
    expect(validateAnnouncementForm({title: '公告\n第二行', body: '正文', category: 'NOTICE', pinned: false})).toContain('公告标题不能包含控制字符或换行。')
    expect(validateAnnouncementForm({title: '公告', body: '文'.repeat(4001), category: 'NOTICE', pinned: false})).toContain('公告正文最多 4000 个字符。')
    expect(validateAnnouncementForm({title: '公告', body: '含\u0001控制', category: 'NOTICE', pinned: false})).toContain('公告正文可含换行，但不能包含其他控制字符。')
    expect(validateAnnouncementForm({title: '公告', body: '正文', category: 'NEWS', pinned: false})).toContain('请选择公告分类。')
    expect(validateAnnouncementForm({title: '公告', body: '正文', category: 'NOTICE', pinned: 'yes' as unknown as boolean})).toContain('请选择是否置顶。')
    // 边界：120 / 4000 码点与 emoji 计长可接受。
    expect(validateAnnouncementForm({title: '公'.repeat(120), body: '📢'.repeat(4000), category: 'OTHER', pinned: false})).toEqual([])
  })
})

describe('announcement error and time helpers', () => {
  it('formats Shanghai time and guards null/invalid values', () => {
    expect(formatAnnouncementTime('2026-12-17T00:00:00Z')).toBe('2026/12/17 08:00:00')
    expect(formatAnnouncementTime(null)).toBe('—')
    expect(formatAnnouncementTime(undefined)).toBe('—')
    expect(formatAnnouncementTime('not-a-time')).toBe('—')
  })

  it('classifies definitive 4xx failures versus unknown outcomes', () => {
    expect(isDefinitiveFailure(new ApiError('ANNOUNCEMENT_REVISION_CONFLICT', '冲突', 409))).toBe(true)
    expect(isDefinitiveFailure(new ApiError('ANNOUNCEMENT_STATUS_INVALID', '非法', 422))).toBe(true)
    expect(isDefinitiveFailure(new ApiError('ANNOUNCEMENT_INPUT_INVALID', '输入', 422))).toBe(true)
    expect(isDefinitiveFailure(new ApiError('ACCESS_DENIED', '拒绝', 403))).toBe(true)
    expect(isDefinitiveFailure(new ApiError('INTERNAL_ERROR', '服务异常', 500))).toBe(false)
    expect(isDefinitiveFailure(new ApiError('NETWORK_UNAVAILABLE', '连接失败', 0))).toBe(false)
    expect(isDefinitiveFailure(new Error('boom'))).toBe(false)
  })

  it('maps announcement error codes to explicit user/admin messages', () => {
    expect(describeAnnouncementError(new ApiError('AUTH_REQUIRED', '请先登录', 401))).toContain('请先登录后再查看公告。')
    expect(describeAnnouncementError(new ApiError('AUTH_REQUIRED', '请先登录', 401), 'admin')).toContain('请先登录后再使用公告管理。')
    expect(describeAnnouncementError(new ApiError('ACCESS_DENIED', '拒绝', 403), 'admin')).toContain('仅管理员可以访问公告管理。')
    expect(describeAnnouncementError(new ApiError('ACCESS_DENIED', '拒绝', 403))).toContain('没有执行该操作的权限。')
    expect(describeAnnouncementError(new ApiError('ANNOUNCEMENT_NOT_FOUND', '不存在', 404))).toContain('该公告不存在或已被移除。')
    expect(describeAnnouncementError(new ApiError('ANNOUNCEMENT_REVISION_CONFLICT', '冲突', 409))).toContain('公告已被更新')
    expect(describeAnnouncementError(new ApiError('ANNOUNCEMENT_STATUS_INVALID', '非法', 422))).toContain('当前公告状态不支持该操作')
    expect(describeAnnouncementError(new ApiError('ANNOUNCEMENT_REQUEST_CONFLICT', '冲突', 409))).toContain('请求编号已用于其他公告操作')
    expect(describeAnnouncementError(new ApiError('PAYLOAD_TOO_LARGE', '过大', 413))).toContain('内容过长')
    expect(describeAnnouncementError(new ApiError('INTERNAL_ERROR', '服务异常', 500))).toContain('服务暂不可用')
    expect(describeAnnouncementError(new ApiError('VALIDATION_FAILED', '公告请求格式不正确', 400))).toBe('公告请求格式不正确')
    expect(describeAnnouncementError(new Error('本地错误'))).toBe('本地错误')
    expect(describeAnnouncementError('未知')).toContain('操作暂未完成')
  })
})

describe('announcement idempotency helpers', () => {
  it('reuses the requestId only for identical content and clears it explicitly', () => {
    let counter = 0
    const nextId = () => `req-${++counter}`
    const createFingerprint = formFingerprint({title: '公告', body: '正文', category: 'NOTICE', pinned: false})
    const first = reserveAnnouncementRequestId({}, pendingKey('create'), createFingerprint, nextId)
    expect(first.requestId).toBe('req-1')
    // 内容不变：沿用原编号，不调用 nextId。
    const same = reserveAnnouncementRequestId(first.pending, pendingKey('create'), createFingerprint, nextId)
    expect(same.requestId).toBe('req-1')
    expect(counter).toBe(1)
    // 内容变化：生成新编号。
    const changed = reserveAnnouncementRequestId(first.pending, pendingKey('create'),
      formFingerprint({title: '公告', body: '正文', category: 'NOTICE', pinned: true}), nextId)
    expect(changed.requestId).toBe('req-2')
    expect(counter).toBe(2)
    // 仅当编号一致时才清除待确认项。
    expect(clearPendingRequest(changed.pending, pendingKey('create'), 'req-1')).toBe(changed.pending)
    expect(clearPendingRequest(changed.pending, pendingKey('create'), 'req-2')).toEqual({})
  })

  it('keys pending requests by scoped operation and includes expectedRevision in fingerprints', () => {
    expect(pendingKey('create')).toBe('create')
    expect(pendingKey('update', 'id-1')).toBe('update:id-1')
    expect(pendingKey('action', 'id-1', 'PUBLISH')).toBe('action:id-1:PUBLISH')
    expect(pendingKey('action', 'id-1', 'OFFLINE')).toBe('action:id-1:OFFLINE')
    const base = formFingerprint({title: '公告', body: '正文', category: 'NOTICE', pinned: false, expectedRevision: 1})
    expect(base).toBe(formFingerprint({title: '公告', body: '正文', category: 'NOTICE', pinned: false, expectedRevision: 1}))
    expect(base).not.toBe(formFingerprint({title: '公告', body: '正文', category: 'NOTICE', pinned: false, expectedRevision: 2}))
    const pending: Record<string, PendingRequest> = {[pendingKey('update', 'id-1')]: {requestId: 'req-9', fingerprint: 'x'}}
    expect(reserveAnnouncementRequestId(pending, pendingKey('update', 'id-2'), 'x', () => 'req-10').requestId).toBe('req-10')
  })
})
