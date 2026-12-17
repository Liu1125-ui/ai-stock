import {request} from './auth'

/** H 批 37 站内公告：用户读取已发布公告；管理员创建/编辑/发布/下线并查看操作历史。 */
export type AnnouncementCategory = 'NOTICE' | 'MAINTENANCE' | 'UPDATE' | 'OTHER'
export type AnnouncementStatus = 'DRAFT' | 'PUBLISHED' | 'OFFLINE'
export type AnnouncementActionType = 'CREATE' | 'UPDATE' | 'PUBLISH' | 'OFFLINE'
export type AnnouncementTransitionAction = 'PUBLISH' | 'OFFLINE'

export interface Announcement {
  announcementId: string
  title: string
  body: string
  category: AnnouncementCategory
  status: AnnouncementStatus
  pinned: boolean
  revision: number
  publishedAt: string | null
  createdBy: string
  updatedBy: string
  createdAt: string
  updatedAt: string
}
/** 用户接口只返回已发布公告的公开字段，不含状态、版本与操作者编号。 */
export interface PublishedAnnouncement {
  announcementId: string
  title: string
  body: string
  category: AnnouncementCategory
  pinned: boolean
  publishedAt: string
  createdAt: string
  updatedAt: string
}
export interface AnnouncementActionRecord {
  actionId: string
  announcementId: string
  actorId: string
  action: AnnouncementActionType
  fromStatus: AnnouncementStatus | null
  toStatus: AnnouncementStatus
  traceId: string
  requestId: string
  createdAt: string
}
export interface AnnouncementList {items: Announcement[]}
export interface PublishedAnnouncementList {items: PublishedAnnouncement[]}
export interface AnnouncementDetail {announcement: Announcement;actions: AnnouncementActionRecord[]}

export const ANNOUNCEMENT_STATUS_OPTIONS: {value: AnnouncementStatus;label: string}[] = [
  {value: 'DRAFT', label: '草稿'},
  {value: 'PUBLISHED', label: '已发布'},
  {value: 'OFFLINE', label: '已下线'},
]
export const ANNOUNCEMENT_CATEGORY_OPTIONS: {value: AnnouncementCategory;label: string}[] = [
  {value: 'NOTICE', label: '通知'},
  {value: 'MAINTENANCE', label: '维护'},
  {value: 'UPDATE', label: '更新'},
  {value: 'OTHER', label: '其他'},
]

export function statusLabel(status: string): string {
  return ANNOUNCEMENT_STATUS_OPTIONS.find(option => option.value === status)?.label || status
}
export function categoryLabel(category: string): string {
  return ANNOUNCEMENT_CATEGORY_OPTIONS.find(option => option.value === category)?.label || category
}
const ACTION_LABELS: Record<AnnouncementActionType, string> = {
  CREATE: '创建', UPDATE: '编辑', PUBLISH: '发布', OFFLINE: '下线',
}
export function actionLabel(action: string): string {
  return ACTION_LABELS[action as AnnouncementActionType] || action
}

/** 缺省/非法追踪编号由服务端回退为 requestId；这里只负责生成客户端请求编号。 */
export function newAnnouncementRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') return crypto.randomUUID()
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, char => {
    const random = Math.random() * 16 | 0
    const value = char === 'x' ? random : (random & 0x3 | 0x8)
    return value.toString(16)
  })
}

export interface AnnouncementCreateInput {requestId: string;title: string;body: string;category: AnnouncementCategory;pinned: boolean}
export interface AnnouncementUpdateInput {requestId: string;title: string;body: string;category: AnnouncementCategory;pinned: boolean;expectedRevision: number}
export interface AnnouncementActionInput {requestId: string;action: AnnouncementTransitionAction;expectedRevision: number}

/** 已登录用户读取已发布公告：置顶优先、发布时间倒序，最多 50 条；身份完全来自会话。 */
export const listPublishedAnnouncements = () => request<PublishedAnnouncementList>('/announcements')

/** 管理员最近 100 条公告，可按状态筛选（空字符串表示全部）。 */
export const listAdminAnnouncements = (status?: AnnouncementStatus | '') =>
  request<AnnouncementList>(status ? '/admin/announcements?status=' + encodeURIComponent(status) : '/admin/announcements')
/** 管理员查看任意公告详情与操作历史（含操作者/动作/前后状态/traceId/时间）。 */
export const getAdminAnnouncement = (announcementId: string) =>
  request<AnnouncementDetail>('/admin/announcements/' + encodeURIComponent(announcementId))
/** 创建公告（DRAFT）；requestId 由客户端生成，结果不明时复用原编号重试。 */
export const createAnnouncement = (input: AnnouncementCreateInput) =>
  request<AnnouncementDetail>('/admin/announcements', 'POST', input)
/** 编辑公告（任意状态）；expectedRevision 为操作前公告版本，冲突返回 409。 */
export const updateAnnouncement = (announcementId: string, input: AnnouncementUpdateInput) =>
  request<AnnouncementDetail>('/admin/announcements/' + encodeURIComponent(announcementId), 'PUT', input)
/** 发布/下线公告；仅 DRAFT/OFFLINE 可发布、PUBLISHED 可下线，非法转换返回 422。 */
export const actOnAnnouncement = (announcementId: string, input: AnnouncementActionInput) =>
  request<AnnouncementDetail>('/admin/announcements/' + encodeURIComponent(announcementId) + '/actions', 'POST', input)
