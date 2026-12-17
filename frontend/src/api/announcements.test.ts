import {beforeEach, expect, it, vi} from 'vitest'
import * as api from './announcements'
import {request} from './auth'

vi.mock('./auth', () => ({request: vi.fn(() => Promise.resolve(null))}))

beforeEach(() => vi.mocked(request).mockClear())

it('wraps user announcements with GET only', async () => {
  await api.listPublishedAnnouncements()
  expect(request).toHaveBeenLastCalledWith('/announcements')
})

it('wraps admin announcement list, detail, create, update and actions', async () => {
  await api.listAdminAnnouncements()
  expect(request).toHaveBeenLastCalledWith('/admin/announcements')
  await api.listAdminAnnouncements('')
  expect(request).toHaveBeenLastCalledWith('/admin/announcements')
  await api.listAdminAnnouncements('DRAFT')
  expect(request).toHaveBeenLastCalledWith('/admin/announcements?status=DRAFT')
  await api.listAdminAnnouncements('PUBLISHED')
  expect(request).toHaveBeenLastCalledWith('/admin/announcements?status=PUBLISHED')
  await api.listAdminAnnouncements('OFFLINE')
  expect(request).toHaveBeenLastCalledWith('/admin/announcements?status=OFFLINE')

  await api.getAdminAnnouncement('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa')
  expect(request).toHaveBeenLastCalledWith('/admin/announcements/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa')
  // 路径参数编码，不把任意字符拼进路径。
  await api.getAdminAnnouncement('a/b c')
  expect(request).toHaveBeenLastCalledWith('/admin/announcements/a%2Fb%20c')

  const create = {requestId: 'req-1', title: '系统维护通知', body: '第一行\n第二行', category: 'MAINTENANCE' as const, pinned: true}
  await api.createAnnouncement(create)
  expect(request).toHaveBeenLastCalledWith('/admin/announcements', 'POST', create)

  const update = {requestId: 'req-2', title: '系统维护通知（更新）', body: '正文', category: 'UPDATE' as const, pinned: false, expectedRevision: 1}
  await api.updateAnnouncement('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', update)
  expect(request).toHaveBeenLastCalledWith('/admin/announcements/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', 'PUT', update)

  await api.actOnAnnouncement('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', {requestId: 'req-3', action: 'PUBLISH', expectedRevision: 2})
  expect(request).toHaveBeenLastCalledWith('/admin/announcements/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/actions', 'POST',
    {requestId: 'req-3', action: 'PUBLISH', expectedRevision: 2})
  await api.actOnAnnouncement('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', {requestId: 'req-4', action: 'OFFLINE', expectedRevision: 3})
  expect(request).toHaveBeenLastCalledWith('/admin/announcements/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/actions', 'POST',
    {requestId: 'req-4', action: 'OFFLINE', expectedRevision: 3})
})

it('provides safe labels and status/category options', () => {
  expect(api.ANNOUNCEMENT_STATUS_OPTIONS.map(option => option.value)).toEqual(['DRAFT', 'PUBLISHED', 'OFFLINE'])
  expect(api.ANNOUNCEMENT_CATEGORY_OPTIONS.map(option => option.value)).toEqual(['NOTICE', 'MAINTENANCE', 'UPDATE', 'OTHER'])
  expect(api.statusLabel('DRAFT')).toBe('草稿')
  expect(api.statusLabel('PUBLISHED')).toBe('已发布')
  expect(api.statusLabel('OFFLINE')).toBe('已下线')
  expect(api.statusLabel('ARCHIVED')).toBe('ARCHIVED')
  expect(api.categoryLabel('NOTICE')).toBe('通知')
  expect(api.categoryLabel('MAINTENANCE')).toBe('维护')
  expect(api.categoryLabel('UPDATE')).toBe('更新')
  expect(api.categoryLabel('OTHER')).toBe('其他')
  expect(api.categoryLabel('NEWS')).toBe('NEWS')
  expect(api.actionLabel('CREATE')).toBe('创建')
  expect(api.actionLabel('UPDATE')).toBe('编辑')
  expect(api.actionLabel('PUBLISH')).toBe('发布')
  expect(api.actionLabel('OFFLINE')).toBe('下线')
  expect(api.actionLabel('DELETE')).toBe('DELETE')
})

it('generates distinct canonical UUID request identifiers', () => {
  const first = api.newAnnouncementRequestId()
  const second = api.newAnnouncementRequestId()
  expect(first).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/)
  expect(first).not.toBe(second)
})
