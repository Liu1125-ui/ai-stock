import {mount} from '@vue/test-utils'
import {expect, it} from 'vitest'
import FeedbackThread from './FeedbackThread.vue'
import type {FeedbackActionRecord, FeedbackMessage} from '../../api/feedback'

const messages: FeedbackMessage[] = [
  {messageId: 'm1', ticketId: 't1', authorId: 'u1', authorRole: 'USER', body: '列表为空\n请检查', createdAt: '2026-09-30T00:00:00Z'},
  {messageId: 'm2', ticketId: 't1', authorId: 'a1', authorRole: 'ADMIN', body: '已定位，正在修复', createdAt: '2026-09-30T01:00:00Z'},
]
const actions: FeedbackActionRecord[] = [
  {actionId: 'x1', ticketId: 't1', actorId: 'u1', actorRole: 'USER', action: 'CREATE', fromStatus: null, toStatus: 'OPEN', traceId: 'trace-0001', requestId: 'req-1', createdAt: '2026-09-30T00:00:00Z'},
  {actionId: 'x2', ticketId: 't1', actorId: 'a1', actorRole: 'ADMIN', action: 'ACCEPT', fromStatus: 'OPEN', toStatus: 'ACCEPTED', traceId: 'trace-0002', requestId: 'req-2', createdAt: '2026-09-30T01:00:00Z'},
]

it('renders user and admin messages with preserved line breaks', () => {
  const wrapper = mount(FeedbackThread, {props: {messages}})
  const items = wrapper.findAll('.message')
  expect(items).toHaveLength(2)
  expect(wrapper.findAll('.from-user')).toHaveLength(1)
  expect(wrapper.findAll('.from-admin')).toHaveLength(1)
  expect(items[0]!.text()).toContain('用户')
  expect(items[1]!.text()).toContain('管理员')
  expect(items[0]!.find('.body').text()).toBe('列表为空\n请检查')
  expect(items[1]!.find('.body').text()).toBe('已定位，正在修复')
  expect(items[0]!.find('time').attributes('datetime')).toBe('2026-09-30T00:00:00Z')
  // 未提供 actions 时不渲染管理员操作历史。
  expect(wrapper.text()).not.toContain('操作历史')
  wrapper.unmount()
})

it('renders action history with actor, from/to status, trace id and time when provided', () => {
  const wrapper = mount(FeedbackThread, {props: {messages, actions}})
  expect(wrapper.text()).toContain('操作历史')
  const entries = wrapper.findAll('.action-entry')
  expect(entries).toHaveLength(2)
  expect(entries[0]!.text()).toContain('提交反馈')
  expect(entries[0]!.text()).toContain('— → 待受理')
  expect(entries[0]!.find('code').text()).toBe('trace-0001')
  expect(entries[1]!.text()).toContain('受理')
  expect(entries[1]!.text()).toContain('管理员 · a1')
  expect(entries[1]!.text()).toContain('待受理 → 已受理')
  expect(entries[1]!.find('code').text()).toBe('trace-0002')
  expect(entries[1]!.find('time').attributes('datetime')).toBe('2026-09-30T01:00:00Z')
  wrapper.unmount()
})

it('shows explicit empty states for messages and actions', () => {
  const wrapper = mount(FeedbackThread, {props: {messages: [], actions: []}})
  expect(wrapper.text()).toContain('暂无消息。')
  expect(wrapper.text()).toContain('暂无操作记录。')
  wrapper.unmount()
})

it('escapes HTML in message bodies and does not inject markup', () => {
  const wrapper = mount(FeedbackThread, {
    props: {messages: [{...messages[0]!, body: '<img src=x onerror="alert(1)">'}]},
  })
  expect(wrapper.find('img').exists()).toBe(false)
  expect(wrapper.find('.body').text()).toBe('<img src=x onerror="alert(1)">')
  wrapper.unmount()
})
