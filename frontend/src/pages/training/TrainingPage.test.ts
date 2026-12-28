
import {flushPromises,mount} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {beforeEach,expect,it,vi} from 'vitest'
import * as api from '../../api/training'
import {modelApplicability,modelComparison} from '../../api/modelEvaluation'
import {useAuthStore} from '../../stores/auth'
import TrainingPage from './TrainingPage.vue'

vi.mock('../../api/training',()=>({
  submitTraining:vi.fn(),trainingHistory:vi.fn(),trainingMetrics:vi.fn(),
  trainingOptions:vi.fn(),trainingStatus:vi.fn(),
}))
vi.mock('../../api/modelEvaluation',()=>({modelComparison:vi.fn(),modelApplicability:vi.fn()}))

const requestId='00000000-0000-0000-0000-000000000001'
const taskId='00000000-0000-0000-0000-000000000002'
const record={requestId,createdAt:'2026-11-11T12:00:00Z'}
const baseTask={taskId,configurationId:'five-day',startedAt:null,finishedAt:null,modelId:null}
const evaluation={mae:0.0249,rmse:0.035,baselineMae:0.0242,direction:0.5,samples:5}

function page(experimentAllowed:boolean){
  const pinia=createPinia()
  useAuthStore(pinia).profile={
    userId:'owner',email:'test@example.com',nickname:'测试',role:'USER',
    status:'ENABLED',emailVerified:true,experimentAllowed,revision:0,
  }
  return mount(TrainingPage,{global:{plugins:[pinia]}})
}

beforeEach(()=>{
  vi.resetAllMocks()
  vi.mocked(modelComparison).mockResolvedValue({ruleVersion:'model-comparison-v1',notice:'仅作历史统计。',items:[],excluded:[]})
  vi.mocked(modelApplicability).mockResolvedValue({ruleVersion:'model-applicability-v1',notice:'仅作历史统计。',marketStateRule:'近 20 个交易日涨跌幅不低于 2% 记为强势。',minSamples:10,groups:[],verifiedRecords:0,classifiedRecords:0,unclassifiedRecords:0,unclassifiedReasons:{}})
  sessionStorage.clear()
  vi.mocked(api.trainingHistory).mockResolvedValue({items:[record],nextCursor:null})
  vi.mocked(api.trainingOptions).mockResolvedValue(['five-day'])
  vi.mocked(api.trainingStatus).mockResolvedValue([{...baseTask,state:'QUEUED'}])
})

it('keeps history available without a submission grant and displays the saved metrics',async()=>{
  vi.mocked(api.trainingOptions).mockResolvedValue([])
  vi.mocked(api.trainingStatus).mockResolvedValueOnce([{...baseTask,state:'SUCCEEDED',modelId:'candidate-id'}])
  vi.mocked(api.trainingMetrics).mockResolvedValue({
    seed:42,selectedEpoch:1,trainingSamples:15,elapsedSeconds:2.5,
    epochHistory:[{epoch:1,trainingMse:0.003,validation:evaluation}],
    heldout2025:evaluation,heldout2026:evaluation,
  })
  const wrapper=page(false)
  try {
    await flushPromises()
    expect(wrapper.find('form').exists()).toBe(false)
    await wrapper.get('.request-list button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('已登记模型版本')
    await wrapper.get('.training-task button').trigger('click')
    await flushPromises()
    expect(api.trainingMetrics).toHaveBeenCalledWith(requestId,taskId)
    expect(wrapper.text()).toContain('2.49%')
    expect(wrapper.text()).toContain('2.42%')
  } finally {wrapper.unmount()}
})

it('reuses the original request number after an interrupted response',async()=>{
  vi.mocked(api.trainingOptions).mockResolvedValue(['five-day','five-day-seed-43'])
  const submit=vi.mocked(api.submitTraining)
  submit.mockRejectedValueOnce(new Error('连接中断')).mockImplementationOnce(async id=>({requestId:id}))
  const wrapper=page(true)
  try {
    await flushPromises()
    await wrapper.get('input[value="five-day-seed-43"]').setValue(true)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.text()).toContain('用原编号重试')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(submit).toHaveBeenCalledTimes(2)
    expect(submit.mock.calls[0]?.[1]).toEqual(['five-day','five-day-seed-43'])
    expect(submit.mock.calls[1]).toEqual(submit.mock.calls[0])
    expect(wrapper.text()).toContain('排队中')
  } finally {wrapper.unmount()}
})

it('explains the current held-out preset and distinguishes waiting for scheduling',async()=>{
  const preset='five-day-heldout-seed-42'
  vi.mocked(api.trainingOptions).mockResolvedValue([preset])
  vi.mocked(api.trainingStatus).mockResolvedValue([{...baseTask,configurationId:preset,state:'AWAITING_DISPATCH'}])
  const wrapper=page(true)
  try {
    await flushPromises()
    expect(wrapper.get('fieldset').text()).toContain('五日 Transformer · 种子 42')
    expect(wrapper.text()).toContain('已归档的历史快照')
    await wrapper.get('.request-list button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('任务已保存，调度器接收后开始排队。')
    expect(wrapper.find('.training-task button').exists()).toBe(false)
  } finally {wrapper.unmount()}
})

it('shows holdout sample count and whether the model beats the shown baseline',async()=>{
  vi.mocked(api.trainingStatus).mockResolvedValue([{...baseTask,state:'SUCCEEDED',modelId:'candidate-id'}])
  vi.mocked(api.trainingMetrics).mockResolvedValue({
    seed:42,selectedEpoch:1,trainingSamples:15,elapsedSeconds:2.5,
    epochHistory:[{epoch:1,trainingMse:0.003,validation:evaluation}],
    holdout:{...evaluation,from:'2026-07-01',through:'2026-11-13',samples:173},
  })
  const wrapper=page(true)
  try {
    await flushPromises()
    await wrapper.get('.request-list button').trigger('click')
    await flushPromises()
    await wrapper.get('.training-task button').trigger('click')
    await flushPromises()
    const table=wrapper.get('.holdout-table')
    expect(table.text()).toContain('173')
    expect(table.text()).toContain('比基线高 0.07 个百分点')
    expect(wrapper.text()).toContain('2026-07-01 至 2026-11-13')
    expect(wrapper.text()).toContain('价格不变基线')
  } finally {wrapper.unmount()}
})

it('compares multiple loaded task reports and highlights the lowest MAE',async()=>{
  const taskB={...baseTask,taskId:'00000000-0000-0000-0000-000000000003',configurationId:'five-day-heldout-seed-43',state:'SUCCEEDED' as const,modelId:'candidate-b'}
  vi.mocked(api.trainingStatus).mockResolvedValue([
    {...baseTask,state:'SUCCEEDED',modelId:'candidate-a'},
    taskB,
  ])
  vi.mocked(api.trainingMetrics)
    .mockResolvedValueOnce({
      seed:42,selectedEpoch:1,trainingSamples:15,elapsedSeconds:2.5,
      epochHistory:[{epoch:1,trainingMse:0.003,validation:evaluation}],
      holdout:{...evaluation,mae:0.025,baselineMae:0.024,from:'2026-07-01',through:'2026-11-13',samples:173},
    })
    .mockResolvedValueOnce({
      seed:43,selectedEpoch:2,trainingSamples:15,elapsedSeconds:3.1,
      epochHistory:[{epoch:1,trainingMse:0.003,validation:evaluation},{epoch:2,trainingMse:0.0025,validation:evaluation}],
      holdout:{...evaluation,mae:0.0245,baselineMae:0.024,from:'2026-07-01',through:'2026-11-13',samples:173},
    })
  const wrapper=page(true)
  try {
    await flushPromises()
    await wrapper.get('.request-list button').trigger('click')
    await flushPromises()
    const btns=wrapper.findAll('.training-task .task-actions button')
    await btns[0]!.trigger('click');await flushPromises()
    await wrapper.findAll('.training-task')[1]!.get('.task-actions button').trigger('click');await flushPromises()
    expect(wrapper.text()).toContain('实验对比与导出')
    expect(wrapper.text()).toContain('本组最低 MAE')
    expect(wrapper.text()).toContain('导出 CSV')
    expect(wrapper.text()).toContain('导出 JSON')
    expect(wrapper.text()).toContain('2.4500%')
  } finally {wrapper.unmount()}
})
