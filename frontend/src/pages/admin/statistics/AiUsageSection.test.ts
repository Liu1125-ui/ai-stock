import {beforeEach,afterEach,it,expect,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import StatisticsPage from './StatisticsPage.vue'
import * as api from '../../../api/adminStatistics'
import * as aiUsageApi from '../../../api/aiUsage'
import {auth,deferred,users,predictions,tasks,market,http,aiUsage,emptyAiUsage} from './statisticsFixtures'
import {ApiError} from '../../../api/auth'
vi.mock('../../../stores/auth',()=>({useAuthStore:()=>auth}))
vi.mock('../../../api/adminStatistics',()=>({getUsers:vi.fn(),getPredictions:vi.fn(),getTasks:vi.fn(),getMarket:vi.fn(),getHttp:vi.fn()}))
vi.mock('../../../api/aiUsage',()=>({getAiUsage:vi.fn()}))
let w:ReturnType<typeof mount>|undefined
beforeEach(()=>{vi.useFakeTimers({toFake:['Date']});vi.setSystemTime(new Date('2026-10-22T04:00:00Z'));auth.profile.role='ADMIN';auth.profile.userId='admin-test';vi.mocked(api.getUsers).mockResolvedValue(users());vi.mocked(api.getPredictions).mockResolvedValue(predictions());vi.mocked(api.getTasks).mockResolvedValue(tasks());vi.mocked(api.getMarket).mockResolvedValue(market());vi.mocked(api.getHttp).mockResolvedValue(http());vi.mocked(aiUsageApi.getAiUsage).mockResolvedValue(aiUsage())})
afterEach(()=>{w?.unmount();vi.resetAllMocks();vi.useRealTimers()})
function page(){w=mount(StatisticsPage,{global:{stubs:{StatisticsChart:true}}});return w}
function section(){return w!.get('[data-test="stat-ai-usage"]')}

it('renders AI usage window, counts, kinds, errors, unknown tokens and concurrency from the six-partition response',async()=>{
 const x=page();await flushPromises();const s=section();const t=s.text()
 expect(t).toContain('AI 用量')
 expect(t).toContain('统计窗口：2026-10-16 至 2026-10-22')
 expect(t).toContain('事件总数');expect(t).toContain('成功');expect(t).toContain('失败');expect(t).toContain('缓存命中');expect(t).toContain('外部请求')
 expect(t).toContain('12.50%')
 expect(t).toContain('未知用量事件')
 expect(t).toContain('并发上限 / 忙拒')
 expect(t).toContain('1 / 1')
 expect(t).toContain('单股分析');expect(t).toContain('预测解释');expect(t).toContain('股票对比解释');expect(t).toContain('股票问答');expect(t).toContain('持仓问答');expect(t).toContain('快速对比')
 expect(t).toContain('并发忙拒（AI_BUSY）');expect(t).toContain('AI 暂不可用（AI_UNAVAILABLE）')
 expect(t).toContain('Prompt tokens · 已知合计');expect(t).toContain('120');expect(t).toContain('Completion tokens · 已知合计');expect(t).toContain('80');expect(t).toContain('Total tokens · 已知合计');expect(t).toContain('200')
 expect(t).toContain('部分事件未返回 token 用量')
 expect(t).toContain('prediction_explanation_slot')
 expect(s.find('[data-test="ai-usage-empty"]').exists()).toBe(false)
 expect(t).toContain('不记录 API key、问题正文、回答正文、邮箱或用户口令')
 expect(x.text()).not.toContain('SENTINEL')
})

it('shows an explicit empty state without inventing token totals or a cache hit rate',async()=>{
 vi.mocked(aiUsageApi.getAiUsage).mockResolvedValue(emptyAiUsage());const x=page();await flushPromises();const t=section().text()
 expect(t).toContain('暂无 AI 用量')
 expect(t).toContain('暂无样本')
 expect(t).toContain('暂无错误码')
 expect(t).toContain('未知')
 expect(t).not.toContain('SENTINEL')
 expect(x.text()).toContain('AI 用量')
})

it('shows a query failure without pretending the window is empty and keeps other sections available',async()=>{
 vi.mocked(aiUsageApi.getAiUsage).mockRejectedValueOnce(new ApiError('STATISTICS_UNAVAILABLE','AI 用量统计暂不可用，请稍后刷新',503));const x=page();await flushPromises();const s=section();const t=s.text()
 expect(t).toContain('AI 用量统计暂不可用，请稍后刷新')
 expect(t).not.toContain('暂无 AI 用量')
 expect(x.get('[data-test="stat-users"]').text()).toContain('用户总数')
 expect(x.get('[data-test="stat-predictions"]').text()).toContain('已受理预测请求')
})

it('retains the last AI usage result with a stale warning when a same-window refresh fails',async()=>{
 const x=page();await flushPromises();expect(section().text()).toContain('事件总数')
 vi.mocked(aiUsageApi.getAiUsage).mockRejectedValueOnce(new ApiError('STATISTICS_UNAVAILABLE','AI 用量统计暂不可用，请稍后刷新',503));await x.get('[data-test="statistics-refresh"]').trigger('click');await flushPromises();const t=section().text()
 expect(t).toContain('尚未刷新')
 expect(t).toContain('事件总数')
 expect(t).toContain('12.50%')
})

it('a 403 on AI usage clears every partition and blocks late administrator data',async()=>{
 const pending=deferred<ReturnType<typeof predictions>>();vi.mocked(api.getPredictions).mockReturnValueOnce(pending.promise);vi.mocked(aiUsageApi.getAiUsage).mockRejectedValueOnce(new ApiError('ACCESS_DENIED','权限已撤销',403));const x=page();await flushPromises();pending.resolve(predictions());await flushPromises()
 expect(x.text()).toContain('访问已失效')
 expect(x.find('[data-test="stat-ai-usage"]').exists()).toBe(false)
 expect(x.text()).not.toContain('已受理预测请求')
})

it('reports an invalid AI response instead of rendering unvalidated fields',async()=>{
 vi.mocked(aiUsageApi.getAiUsage).mockRejectedValueOnce(new ApiError('INVALID_RESPONSE','AI 用量响应不完整或格式不正确，请稍后刷新',502));const x=page();await flushPromises();const t=section().text()
 expect(t).toContain('AI 用量响应不完整或格式不正确')
 expect(t).not.toContain('暂无 AI 用量')
 expect(t).not.toContain('SENTINEL')
 expect(x.get('[data-test="stat-tasks"]').text()).toContain('创建任务')
})
