import {mount,flushPromises} from '@vue/test-utils'
import {beforeEach,it,expect,vi} from 'vitest'
import {ApiError} from '../api/auth'
import RecordPredictionTrade from './RecordPredictionTrade.vue'
import {addSimulationTrades,getSimulationTrades} from '../api/simulation'
import type {PredictionRecord} from '../api/predictions'

const push=vi.fn()
vi.mock('vue-router',()=>({useRouter:()=> ({push})}))
vi.mock('../api/simulation',()=>({getSimulationTrades:vi.fn(),addSimulationTrades:vi.fn()}))

const record={predictionId:'33333333-3333-3333-3333-333333333333',operationId:'op',modelId:'44444444-4444-4444-4444-444444444444',
 instrumentId:'SH600030',horizon:5,state:'SUCCEEDED',errorCode:null,hidden:false,createdAt:'2026-12-16T01:30:00Z',expiresAt:'2026-12-16T01:33:00Z',
 modelSnapshot:{artifactId:'transformer-s3-test',manifestHash:'a',checkpointHash:'b',revision:3,manifest:{trainingCutoff:'2023-12-31'}},
 snapshot:{input:{inputVersionId:'in',rawVersionId:'raw',inputHash:'h',rawContentHash:'rh',originDate:'2026-12-15',originRawClose:'10.000000'},
  prediction:{publicationRevision:3,referenceBasis:'ORIGIN_SHARE_BASIS',points:[1,2,3,4,5].map(step=>({step,targetDate:`2026-12-${15+step}`,ratio:'1.01',referencePrice:'10.10'}))}}} as PredictionRecord

async function open(){
 vi.mocked(getSimulationTrades).mockResolvedValue([{id:'SH600004',date:'2026-12-15',qty:100,price:1000,fee:500},{id:'SH600004',date:'2026-12-16',qty:-100,price:1100,fee:500}])
 const wrapper=mount(RecordPredictionTrade,{props:{record}})
 await flushPromises()
 return wrapper
}

beforeEach(()=>{push.mockReset();vi.mocked(addSimulationTrades).mockReset();vi.mocked(getSimulationTrades).mockReset()})

it('brings stock and prediction metadata and requires an explicit confirm with reason',async()=>{
 const w=await open()
 expect(w.get('[data-test="record-prediction-meta"]').text()).toContain('SH600030')
 expect(w.get('[data-test="record-prediction-meta"]').text()).toContain('2026-12-15')
 expect(w.get('[data-test="record-prediction-meta"]').text()).toContain('33333333')
 expect(addSimulationTrades).not.toHaveBeenCalled()
 await w.get('[data-test="record-date"]').setValue('2026-12-16')
 await w.get('[data-test="record-qty"]').setValue('100')
 await w.get('[data-test="record-price"]').setValue('10.10')
 await w.get('[data-test="record-fee"]').setValue('5.00')
 await w.get('form').trigger('submit')
 await flushPromises()
 expect(addSimulationTrades).not.toHaveBeenCalled()
 expect(w.get('[data-test="record-error"]').text()).toContain('个人理由')
 w.unmount()
})

it('submits pending rows with prediction reference and navigates to the review tab',async()=>{
 vi.mocked(addSimulationTrades).mockResolvedValue([])
 const w=await open()
 await w.get('[data-test="record-date"]').setValue('2026-12-16')
 await w.get('[data-test="record-qty"]').setValue('100')
 await w.get('[data-test="record-price"]').setValue('10.10')
 await w.get('[data-test="record-fee"]').setValue('5.00')
 await w.get('[data-test="record-reason"]').setValue('看好后市')
 await w.get('[data-test="record-note"]').setValue('首笔试探')
 await w.get('form').trigger('submit')
 await flushPromises()
 expect(addSimulationTrades).toHaveBeenCalledTimes(1)
 const payload=vi.mocked(addSimulationTrades).mock.calls[0]![0]
 expect(payload.requestId).toMatch(/^[0-9a-f-]{36}$/)
 expect(payload.expected).toBe(2)
 expect(payload.rows).toHaveLength(1)
 expect(payload.rows[0]).toMatchObject({id:'SH600030',date:'2026-12-16',qty:100,price:1010,fee:500,note:'首笔试探',
  prediction:{predictionId:record.predictionId,reason:'看好后市'}})
 expect(w.emitted('recorded')?.[0]).toEqual([record.predictionId])
 expect(push).toHaveBeenCalledWith({path:'/simulation',query:{tab:'review',predictionId:record.predictionId}})
 w.unmount()
})

it('keeps the modal open, shows readable errors and ignores double submits',async()=>{
 let reject!:(e:unknown)=>void
 vi.mocked(addSimulationTrades).mockReturnValueOnce(new Promise((_,r)=>reject=r) as any)
 const w=await open()
 await w.get('[data-test="record-date"]').setValue('2026-12-16')
 await w.get('[data-test="record-qty"]').setValue('100')
 await w.get('[data-test="record-price"]').setValue('10.10')
 await w.get('[data-test="record-fee"]').setValue('5.00')
 await w.get('[data-test="record-reason"]').setValue('看好后市')
 await w.get('form').trigger('submit')
 await w.get('form').trigger('submit')
 expect(addSimulationTrades).toHaveBeenCalledTimes(1)
 reject(new ApiError('SIMULATION_PREDICTION_TIME_VIOLATION','预测生成日期晚于成交日期，不能用之后才生成的预测解释该笔模拟交易',422))
 await flushPromises()
 expect(w.get('[data-test="record-error"]').text()).toContain('晚于成交日期')
 expect(push).not.toHaveBeenCalled()
 expect(w.emitted('close')).toBeUndefined()
 w.unmount()
})

it('reloads ledger and reports conflict without silently retrying a new request',async()=>{
 vi.mocked(addSimulationTrades).mockRejectedValueOnce(new ApiError('REVISION_CONFLICT','记录已变化，请刷新后核对再操作',409))
 const w=await open()
 await w.get('[data-test="record-date"]').setValue('2026-12-16')
 await w.get('[data-test="record-qty"]').setValue('100')
 await w.get('[data-test="record-price"]').setValue('10.10')
 await w.get('[data-test="record-fee"]').setValue('0')
 await w.get('[data-test="record-reason"]').setValue('理由')
 await w.get('form').trigger('submit')
 await flushPromises()
 expect(w.get('[data-test="record-error"]').text()).toContain('已重新读取模拟账本')
 expect(getSimulationTrades).toHaveBeenCalledTimes(2)
 expect(addSimulationTrades).toHaveBeenCalledTimes(1)
 w.unmount()
})
