import {mount,flushPromises} from '@vue/test-utils'
import {beforeEach,it,expect,vi} from 'vitest'
import SimulationReview from './SimulationReview.vue'
import {getSimulationTrades} from '../../api/simulation'
import {prediction} from '../../api/predictions'
import {verificationHistory} from '../../api/verifications'
import type {PredictionRecord} from '../../api/predictions'
import type {Trade} from '../../components/userTools'

vi.mock('../../api/simulation',()=>({getSimulationTrades:vi.fn()}))
vi.mock('../../api/predictions',()=>({prediction:vi.fn()}))
vi.mock('../../api/verifications',()=>({verificationHistory:vi.fn()}))
const stubRouterLink={template:'<a><slot/></a>'}

const PREDICTION_ID='33333333-3333-3333-3333-333333333333'
const trade:Trade={seq:1,id:'SH600030',date:'2026-12-16',qty:100,price:1010,fee:500,note:'首笔',voided:false,
 prediction:{predictionId:PREDICTION_ID,originDate:'2026-12-15',modelVersionId:'44444444-4444-4444-4444-444444444444',reason:'看好后市',recordedAt:'2026-12-16T02:00:00Z'}}
const record={predictionId:PREDICTION_ID,instrumentId:'SH600030',modelId:'44444444-4444-4444-4444-444444444444',hidden:false,state:'SUCCEEDED',horizon:5,
 modelSnapshot:{artifactId:'transformer-s3-test',revision:3},
 snapshot:{input:{originDate:'2026-12-15',originRawClose:'10.00'},prediction:{points:[1,2,3,4,5].map(step=>({step,targetDate:`2026-12-${15+step}`,ratio:'1.01',referencePrice:'10.10'}))}}} as unknown as PredictionRecord
function verification(verified=2){
 const states=['VERIFIED','VERIFIED','WAITING','WAITING','WAITING']
 const errors=[
  {normalizedAbsoluteError:'0.01',baselineNormalizedAbsoluteError:'0.05'},
  {normalizedAbsoluteError:'0.02',baselineNormalizedAbsoluteError:'0.06'},
 ]
 const points=states.map((state,i)=>({step:i+1,targetDate:`2026-12-${16+i}`,state,referencePrice:'10.10',
  actualPrice:state==='VERIFIED'?(i===0?'10.50':'10.60'):null,signedError:state==='VERIFIED'?'-0.40':null,absoluteError:state==='VERIFIED'?'0.40':null,
  ...(state==='VERIFIED'?errors[i]:{})}))
 return {predictionId:PREDICTION_ID,page:1,size:20,total:verified?1:0,cutoffDate:'2026-12-17',expectedPoints:points.map(p=>({...p,state:p.state==='VERIFIED'?'VERIFIED':'WAITING'})),
  currentVersionId:'v1',current:{verificationVersionId:'v1',dueThrough:'2026-12-17',result:{state:'PARTIAL',verifiedCount:verified,points}},items:[],latestAttempt:null} as any
}

beforeEach(()=>{vi.mocked(getSimulationTrades).mockReset();vi.mocked(prediction).mockReset();vi.mocked(verificationHistory).mockReset()})

it('shows model error, baseline error, simulation pnl and progress separately with saved metadata',async()=>{
 vi.mocked(getSimulationTrades).mockResolvedValue([trade])
 vi.mocked(prediction).mockResolvedValue(record)
 vi.mocked(verificationHistory).mockResolvedValue(verification())
 const w=mount(SimulationReview,{props:{owner:'u1'},global:{stubs:{RouterLink:stubRouterLink}}})
 await flushPromises()
 const meta=w.get('[data-test="review-saved-meta"]').text()
 expect(meta).toContain('2026-12-15')
 expect(meta).toContain('44444444')
 expect(meta).toContain('看好后市')
 expect(w.get('[data-test="review-timing"]').text()).toContain('事前关联')
 expect(w.get('[data-test="review-model-error"]').text()).toBe('1.50%')
 expect(w.get('[data-test="review-baseline-error"]').text()).toBe('5.50%')
 expect(w.get('[data-test="review-sim-pnl"]').text()).toBe('+45.00 元')
 expect(w.get('[data-test="review-pnl-formula"]').text()).toContain('净股数 100 股')
 expect(w.get('[data-test="review-pnl-formula"]').text()).toContain('最新已核验价 10.60 元（2026-12-17）')
 expect(w.get('[data-test="review-pnl-formula"]').text()).toContain('净现金流 -1015.00 元')
 expect(w.get('[data-test="review-progress"]').text()).toContain('已核验 2/5 个交易日')
 expect(w.get('[data-test="review-trades"]').text()).toContain('买入 100 股')
 w.unmount()
})

it('keeps saved trades visible and offers a separate retry when prediction service fails',async()=>{
 vi.mocked(getSimulationTrades).mockResolvedValue([trade])
 vi.mocked(prediction).mockRejectedValueOnce(new Error('预测服务暂不可用')).mockResolvedValueOnce(record)
 vi.mocked(verificationHistory).mockResolvedValue(verification())
 const w=mount(SimulationReview,{props:{owner:'u1'},global:{stubs:{RouterLink:stubRouterLink}}})
 await flushPromises()
 expect(w.get('[data-test="review-saved-meta"]').text()).toContain('2026-12-15')
 expect(w.get('[data-test="review-prediction-error"]').text()).toContain('预测服务暂不可用')
 expect(w.get('[data-test="review-prediction-error"]').text()).toContain('模拟交易与登记信息不受影响')
 expect(w.get('[data-test="review-trades"]').text()).toContain('买入 100 股')
 expect(w.text()).toContain('SH600030')
 // 核验仍可读取时，盈亏与误差照常展示。
 expect(w.get('[data-test="review-sim-pnl"]').text()).toBe('+45.00 元')
 await w.get('[data-test="review-retry-prediction"]').trigger('click')
 await flushPromises()
 expect(w.find('[data-test="review-prediction-error"]').exists()).toBe(false)
 expect(vi.mocked(prediction)).toHaveBeenCalledTimes(2)
 w.unmount()
})

it('shows hidden-prediction notice and after-due backfill warning without pretending ex-ante decision',async()=>{
 const late={...trade,prediction:{...trade.prediction!,recordedAt:'2026-12-18T02:00:00Z'}}
 vi.mocked(getSimulationTrades).mockResolvedValue([late])
 vi.mocked(prediction).mockResolvedValue({...record,hidden:true})
 vi.mocked(verificationHistory).mockResolvedValue(verification(0))
 const w=mount(SimulationReview,{props:{owner:'u1'},global:{stubs:{RouterLink:stubRouterLink}}})
 await flushPromises()
 expect(w.get('[data-test="review-timing"]').text()).toContain('不构成事前预测决策')
 expect(w.get('[data-test="review-backfill-flag"]').text()).toContain('事后补记')
 expect(w.find('[data-test="review-hidden-notice"]').exists()).toBe(true)
 expect(w.find('[data-test="review-compare"]').exists()).toBe(false)
 expect(w.get('[data-test="review-saved-meta"]').text()).toContain('看好后市')
 w.unmount()
})

it('shows an empty state when no active trades reference a prediction',async()=>{
 vi.mocked(getSimulationTrades).mockResolvedValue([{id:'SH600030',date:'2026-12-16',qty:100,price:1010,fee:500,voided:false}])
 const w=mount(SimulationReview,{props:{owner:'u1'},global:{stubs:{RouterLink:stubRouterLink}}})
 await flushPromises()
 expect(w.find('[data-test="review-empty"]').exists()).toBe(true)
 expect(vi.mocked(prediction)).not.toHaveBeenCalled()
 w.unmount()
})
