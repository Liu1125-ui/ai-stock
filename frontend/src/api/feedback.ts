import {request} from './auth'

/** G 批 36 用户反馈：本人提交/查看/回复/关闭/重新反馈，管理员筛选/查看/受理/回复/关闭与操作历史。 */
export type FeedbackStatus = 'OPEN' | 'ACCEPTED' | 'REPLIED' | 'CLOSED'
export type FeedbackCategory = 'BUG' | 'SUGGESTION' | 'DATA' | 'ACCOUNT' | 'OTHER'
export type FeedbackActorRole = 'USER' | 'ADMIN'
export type FeedbackActionType = 'CREATE' | 'REPLY' | 'CLOSE' | 'REOPEN' | 'ACCEPT'
export type UserFeedbackAction = 'REPLY' | 'CLOSE' | 'REOPEN'
export type AdminFeedbackAction = 'ACCEPT' | 'REPLY' | 'CLOSE'

export interface FeedbackTicket {
  ticketId: string
  ownerId: string
  subject: string
  category: FeedbackCategory
  status: FeedbackStatus
  revision: number
  createdAt: string
  updatedAt: string
  closedAt: string | null
}
export interface FeedbackMessage {
  messageId: string
  ticketId: string
  authorId: string
  authorRole: FeedbackActorRole
  body: string
  createdAt: string
}
export interface FeedbackActionRecord {
  actionId: string
  ticketId: string
  actorId: string
  actorRole: FeedbackActorRole
  action: FeedbackActionType
  fromStatus: FeedbackStatus | null
  toStatus: FeedbackStatus
  traceId: string
  requestId: string
  createdAt: string
}
export interface FeedbackList {items: FeedbackTicket[]}
export interface FeedbackDetail {ticket: FeedbackTicket;messages: FeedbackMessage[]}
export interface AdminFeedbackDetail extends FeedbackDetail {actions: FeedbackActionRecord[]}

export const FEEDBACK_STATUS_OPTIONS: {value: FeedbackStatus;label: string}[] = [
  {value: 'OPEN', label: '待受理'},
  {value: 'ACCEPTED', label: '已受理'},
  {value: 'REPLIED', label: '已回复'},
  {value: 'CLOSED', label: '已关闭'},
]
export const FEEDBACK_CATEGORY_OPTIONS: {value: FeedbackCategory;label: string}[] = [
  {value: 'BUG', label: '功能异常'},
  {value: 'SUGGESTION', label: '功能建议'},
  {value: 'DATA', label: '数据问题'},
  {value: 'ACCOUNT', label: '账号与权限'},
  {value: 'OTHER', label: '其他'},
]

export function statusLabel(status: string): string {
  return FEEDBACK_STATUS_OPTIONS.find(option => option.value === status)?.label || status
}
export function categoryLabel(category: string): string {
  return FEEDBACK_CATEGORY_OPTIONS.find(option => option.value === category)?.label || category
}
const ACTION_LABELS: Record<FeedbackActionType, string> = {
  CREATE: '提交反馈', REPLY: '回复', CLOSE: '关闭工单', REOPEN: '重新反馈', ACCEPT: '受理',
}
export function actionLabel(action: string): string {
  return ACTION_LABELS[action as FeedbackActionType] || action
}
export function actorRoleLabel(role: string): string {
  if (role === 'USER') return '用户'
  if (role === 'ADMIN') return '管理员'
  return role
}

/** 缺省/非法追踪编号由服务端回退为 requestId；这里只负责生成客户端请求编号。 */
export function newFeedbackRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') return crypto.randomUUID()
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, char => {
    const random = Math.random() * 16 | 0
    const value = char === 'x' ? random : (random & 0x3 | 0x8)
    return value.toString(16)
  })
}

export interface FeedbackCreateInput {requestId: string;subject: string;category: FeedbackCategory;body: string}
export interface FeedbackUserActionInput {requestId: string;action: UserFeedbackAction;body?: string;expectedRevision: number}
export interface FeedbackAdminActionInput {requestId: string;action: AdminFeedbackAction;body?: string;expectedRevision: number}

function actionPayload(input: {requestId: string;action: string;body?: string;expectedRevision: number}) {
  return input.body === undefined
    ? {requestId: input.requestId, action: input.action, expectedRevision: input.expectedRevision}
    : {requestId: input.requestId, action: input.action, body: input.body, expectedRevision: input.expectedRevision}
}

/** 本人最近 50 条反馈摘要；不接受用户 ID 参数，身份完全来自会话。 */
export const listMyFeedback = () => request<FeedbackList>('/feedback')
/** 提交反馈；requestId 由客户端生成，结果不明时复用原编号重试。 */
export const createFeedback = (input: FeedbackCreateInput) => request<FeedbackDetail>('/feedback', 'POST', input)
/** 本人查看自己的一条工单；非本人由服务端统一 404。 */
export const getMyFeedback = (ticketId: string) => request<FeedbackDetail>('/feedback/' + encodeURIComponent(ticketId))
/** 本人回复/关闭/重新反馈；expectedRevision 为操作前工单版本，冲突返回 409。 */
export const actOnMyFeedback = (ticketId: string, input: FeedbackUserActionInput) =>
  request<FeedbackDetail>('/feedback/' + encodeURIComponent(ticketId) + '/actions', 'POST', actionPayload(input))

/** 管理员最近 100 条反馈，可按状态筛选（空字符串表示全部）。 */
export const listAdminFeedback = (status?: FeedbackStatus | '') =>
  request<FeedbackList>(status ? '/admin/feedback?status=' + encodeURIComponent(status) : '/admin/feedback')
/** 管理员查看任意工单详情与操作历史。 */
export const getAdminFeedback = (ticketId: string) => request<AdminFeedbackDetail>('/admin/feedback/' + encodeURIComponent(ticketId))
/** 管理员受理/回复/关闭；返回最新工单与操作历史。 */
export const actOnAdminFeedback = (ticketId: string, input: FeedbackAdminActionInput) =>
  request<AdminFeedbackDetail>('/admin/feedback/' + encodeURIComponent(ticketId) + '/actions', 'POST', actionPayload(input))
