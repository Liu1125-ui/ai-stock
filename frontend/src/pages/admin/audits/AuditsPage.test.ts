import {afterEach,beforeEach,expect,it,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import AuditsPage from './AuditsPage.vue'
import * as api from '../../../api/audits'
import {auth,userAudit,modelAudit,deferred} from './auditFixtures'
import {ApiError} from '../../../api/auth'
import type {UserAuditItem,ModelAuditItem} from '../../../api/audits'
vi.mock('../../../stores/auth',()=>({useAuthStore:()=>auth}))
vi.mock('../../../api/audits',()=>({listUserAudits:vi.fn(),listModelAudits:vi.fn()}))
let w:ReturnType<typeof mount>|undefined
const stubs={RouterLink:{props:['to'],template:'<a :href="to"><slot/></a>'}}
beforeEach(()=>{
  auth.profile.role='ADMIN';auth.profile.userId='admin-test';auth.refresh.mockResolvedValue(undefined)
  vi.mocked(api.listUserAudits).mockResolvedValue([userAudit(1)])
  vi.mocked(api.listModelAudits).mockResolvedValue([modelAudit(1)])
})
afterEach(()=>{w?.unmount();w=undefined;vi.resetAllMocks()})
function mountPage(){w=mount(AuditsPage,{global:{stubs}});return w}

it('queries both endpoints, merges newest first and offers the task-history link',async()=>{
  vi.mocked(api.listUserAudits).mockResolvedValue([
    {...userAudit(1,{occurredAt:'2026-12-16T01:00:00Z'}),reason:'敏感理由-用户侧',email:'member@example.com'} as unknown as UserAuditItem,
    userAudit(2,{occurredAt:'2026-12-16T03:00:00Z'}),
  ])
  vi.mocked(api.listModelAudits).mockResolvedValue([
    {...modelAudit(1,{occurredAt:'2026-12-16T02:00:00Z'}),reason:'敏感理由-模型侧',resultJson:'{"secret":1}',email:'admin@example.com'} as unknown as ModelAuditItem,
  ])
  const x=mountPage();await flushPromises()
  expect(api.listUserAudits).toHaveBeenCalledWith('',20)
  expect(api.listModelAudits).toHaveBeenCalledWith('',20)
  const text=x.text()
  expect(text).toContain('audit-2');expect(text).toContain('event-1');expect(text).toContain('audit-1')
  expect(text.indexOf('audit-2')).toBeLessThan(text.indexOf('event-1'))
  expect(text.indexOf('event-1')).toBeLessThan(text.indexOf('audit-1'))
  expect(text).toContain('用户审计');expect(text).toContain('模型审计')
  expect(text).toContain('账号状态修改');expect(text).toContain('ACCOUNT_STATUS');expect(text).toContain('发布');expect(text).toContain('PUBLISH')
  expect(text).toContain('成功');expect(text).toContain('已记录');expect(text).toContain('查询时间')
  for(const forbidden of ['敏感理由-用户侧','敏感理由-模型侧','member@example.com','admin@example.com','secret'])expect(text).not.toContain(forbidden)
  const link=x.get('[data-test="audit-task-history"]')
  expect(link.text()).toBe('任务操作历史')
  expect(link.attributes('href')).toBe('/admin/tasks')
  expect(x.get('[data-test="audit-query"]').attributes('type')).toBe('submit')
  expect(x.get('[data-test="audit-clear"]').attributes('type')).toBe('button')
})

it('applies the trimmed trace filter and clears old rows before the new response arrives',async()=>{
  const x=mountPage();await flushPromises()
  const pendingUser=deferred<UserAuditItem[]>(),pendingModel=deferred<ModelAuditItem[]>()
  vi.mocked(api.listUserAudits).mockReturnValueOnce(pendingUser.promise)
  vi.mocked(api.listModelAudits).mockReturnValueOnce(pendingModel.promise)
  await x.get('[data-test="audit-trace"]').setValue(' trace-abc ')
  await x.get('form').trigger('submit')
  expect(api.listUserAudits).toHaveBeenLastCalledWith('trace-abc',20)
  expect(api.listModelAudits).toHaveBeenLastCalledWith('trace-abc',20)
  expect(x.find('[data-test="audit-table"]').exists()).toBe(false)
  expect(x.text()).not.toContain('audit-1')
  expect(x.get('[data-test="audit-query"]').attributes('disabled')).toBeDefined()
  expect(x.get('[data-test="audit-clear"]').attributes('disabled')).toBeDefined()
  pendingUser.resolve([userAudit(9,{traceId:'trace-abc'})])
  pendingModel.resolve([modelAudit(9,{traceId:'op-abc',operationId:'op-abc'})])
  await flushPromises()
  expect(x.text()).toContain('audit-9');expect(x.text()).toContain('event-9')
  expect(x.text()).not.toContain('audit-1')
})

it('clear filter empties the input and reloads recent records from both sources',async()=>{
  const x=mountPage();await flushPromises()
  await x.get('[data-test="audit-trace"]').setValue('trace-abc')
  await x.get('form').trigger('submit');await flushPromises()
  expect(api.listUserAudits).toHaveBeenLastCalledWith('trace-abc',20)
  await x.get('[data-test="audit-clear"]').trigger('click');await flushPromises()
  expect((x.get('[data-test="audit-trace"]').element as HTMLInputElement).value).toBe('')
  expect(api.listUserAudits).toHaveBeenLastCalledWith('',20)
  expect(api.listModelAudits).toHaveBeenLastCalledWith('',20)
})

it('filters user audits by announcement/target id and skips model audits',async()=>{
  const x=mountPage();await flushPromises()
  vi.mocked(api.listUserAudits).mockClear();vi.mocked(api.listModelAudits).mockClear()
  const target='00000000-0000-0000-0000-0000000000aa'
  await x.get('[data-test="audit-target"]').setValue(' '+target+' ')
  vi.mocked(api.listUserAudits).mockResolvedValueOnce([userAudit(5,{targetId:target,action:'ANNOUNCEMENT_PUBLISH',traceId:'trace-announce'})])
  await x.get('form').trigger('submit');await flushPromises()
  expect(api.listUserAudits).toHaveBeenLastCalledWith('',20,target)
  expect(api.listModelAudits).not.toHaveBeenCalled()
  expect(x.get('[data-test="audit-target-note"]').text()).toContain('仅查询用户审计')
  expect(x.get('[data-test="audit-table"]').text()).toContain('audit-5')
  expect(x.get('[data-test="audit-table"]').text()).toContain('公告发布')
  expect((x.get('[data-test="audit-target"]').element as HTMLInputElement).value).toBe(target)
  await x.get('[data-test="audit-clear"]').trigger('click');await flushPromises()
  expect((x.get('[data-test="audit-target"]').element as HTMLInputElement).value).toBe('')
  expect(api.listUserAudits).toHaveBeenLastCalledWith('',20)
  expect(api.listModelAudits).toHaveBeenLastCalledWith('',20)
  expect(x.find('[data-test="audit-target-note"]').exists()).toBe(false)
})

it('rejects invalid target filters before calling the API',async()=>{
  const x=mountPage();await flushPromises()
  vi.mocked(api.listUserAudits).mockClear();vi.mocked(api.listModelAudits).mockClear()
  await x.get('[data-test="audit-target"]').setValue('x'.repeat(65))
  await x.get('form').trigger('submit');await flushPromises()
  expect(x.get('[data-test="audit-input-error"]').text()).toContain('公告/目标编号最多64个字符')
  expect(api.listUserAudits).not.toHaveBeenCalled();expect(api.listModelAudits).not.toHaveBeenCalled()
})

it('shows partial results and names whichever source is unavailable',async()=>{
  vi.mocked(api.listModelAudits).mockRejectedValueOnce(new ApiError('PREDICTION_SERVICE_UNAVAILABLE','模型服务暂不可用',503))
  const x=mountPage();await flushPromises()
  expect(x.get('[data-test="audit-unavailable"]').text()).toContain('模型审计暂不可用')
  expect(x.get('[data-test="audit-source-errors"]').text()).toContain('模型审计：模型服务暂不可用')
  expect(x.get('[data-test="audit-table"]').text()).toContain('audit-1')
  expect(x.text()).not.toContain('当前条件下没有匹配的操作记录')

  vi.mocked(api.listUserAudits).mockRejectedValueOnce(new ApiError('USER_SERVICE_UNAVAILABLE','用户服务暂不可用',503))
  vi.mocked(api.listModelAudits).mockResolvedValueOnce([modelAudit(2)])
  await x.get('[data-test="audit-clear"]').trigger('click');await flushPromises()
  expect(x.get('[data-test="audit-unavailable"]').text()).toContain('用户审计暂不可用')
  expect(x.get('[data-test="audit-source-errors"]').text()).toContain('用户审计：用户服务暂不可用')
  expect(x.get('[data-test="audit-table"]').text()).toContain('event-2')
  expect(x.get('[data-test="audit-table"]').text()).not.toContain('audit-1')
})

it('reports both sources unavailable without pretending there are no matching records',async()=>{
  vi.mocked(api.listUserAudits).mockRejectedValueOnce(new ApiError('USER_SERVICE_UNAVAILABLE','用户服务暂不可用',503))
  vi.mocked(api.listModelAudits).mockRejectedValueOnce(new ApiError('PREDICTION_SERVICE_UNAVAILABLE','模型服务暂不可用',503))
  const x=mountPage();await flushPromises()
  expect(x.get('[data-test="audit-unavailable"]').text()).toContain('操作审计暂不可用')
  expect(x.get('[data-test="audit-source-errors"]').text()).toContain('用户审计：用户服务暂不可用')
  expect(x.get('[data-test="audit-source-errors"]').text()).toContain('模型审计：模型服务暂不可用')
  expect(x.find('[data-test="audit-table"]').exists()).toBe(false)
  expect(x.text()).not.toContain('当前条件下没有匹配的操作记录')
})

it('shows the empty state only when both sources succeed with no records',async()=>{
  vi.mocked(api.listUserAudits).mockResolvedValueOnce([])
  vi.mocked(api.listModelAudits).mockResolvedValueOnce([])
  const x=mountPage();await flushPromises()
  expect(x.get('[data-test="audit-empty"]').text()).toContain('当前条件下没有匹配的操作记录')
  expect(x.find('[data-test="audit-unavailable"]').exists()).toBe(false)
  expect(x.find('[data-test="audit-table"]').exists()).toBe(false)
})

it('clears data on a 403 and asks the auth store to re-check the administrator role',async()=>{
  vi.mocked(api.listUserAudits).mockRejectedValueOnce(new ApiError('ACCESS_DENIED','无权限',403))
  vi.mocked(api.listModelAudits).mockResolvedValueOnce([modelAudit(1)])
  const x=mountPage();await flushPromises()
  expect(x.get('[data-test="audit-denied"]').text()).toContain('管理员访问已失效')
  expect(x.text()).not.toContain('event-1')
  expect(x.find('[data-test="audit-table"]').exists()).toBe(false)
  expect(auth.refresh).toHaveBeenCalledTimes(1)
})

it('shows a login-expired message on 401 without refreshing the profile again',async()=>{
  vi.mocked(api.listUserAudits).mockRejectedValueOnce(new ApiError('AUTH_REQUIRED','请先登录',401))
  vi.mocked(api.listModelAudits).mockResolvedValueOnce([modelAudit(1)])
  const x=mountPage();await flushPromises()
  expect(x.get('[data-test="audit-denied"]').text()).toContain('登录状态已失效')
  expect(auth.refresh).not.toHaveBeenCalled()
  expect(x.text()).not.toContain('event-1')
})

it('shows the administrator-only notice and makes no request for an ordinary user',async()=>{
  auth.profile.role='USER'
  const x=mountPage();await flushPromises()
  expect(x.get('[data-test="audit-not-admin"]').text()).toContain('仅管理员')
  expect(api.listUserAudits).not.toHaveBeenCalled()
  expect(api.listModelAudits).not.toHaveBeenCalled()
})

it('rejects an overlong or control-character trace before calling either endpoint',async()=>{
  const x=mountPage();await flushPromises()
  await x.get('[data-test="audit-trace"]').setValue('a'.repeat(65))
  await x.get('form').trigger('submit');await flushPromises()
  expect(x.get('[data-test="audit-input-error"]').text()).toContain('最多64个字符')
  expect(api.listUserAudits).toHaveBeenCalledTimes(1)
  await x.get('[data-test="audit-trace"]').setValue('bad'+String.fromCharCode(7)+'trace')
  await x.get('form').trigger('submit');await flushPromises()
  expect(x.get('[data-test="audit-input-error"]').text()).toContain('控制字符')
  expect(api.listUserAudits).toHaveBeenCalledTimes(1)
  expect(api.listModelAudits).toHaveBeenCalledTimes(1)
})

it('blocks duplicate in-flight queries and ignores pending results after role loss or unmount',async()=>{
  const pendingUser=deferred<UserAuditItem[]>(),pendingModel=deferred<ModelAuditItem[]>()
  vi.mocked(api.listUserAudits).mockReturnValueOnce(pendingUser.promise)
  vi.mocked(api.listModelAudits).mockReturnValueOnce(pendingModel.promise)
  const x=mountPage();await flushPromises()
  expect(x.get('[data-test="audit-query"]').attributes('disabled')).toBeDefined()
  await x.get('form').trigger('submit')
  expect(api.listUserAudits).toHaveBeenCalledTimes(1)
  expect(api.listModelAudits).toHaveBeenCalledTimes(1)
  auth.profile.role='USER';await flushPromises()
  expect(x.text()).toContain('仅管理员')
  pendingUser.resolve([userAudit(1)]);pendingModel.resolve([modelAudit(1)]);await flushPromises()
  expect(x.text()).not.toContain('audit-1');expect(x.text()).not.toContain('event-1')
  expect(x.find('[data-test="audit-table"]').exists()).toBe(false)
})
