import {mount,flushPromises} from '@vue/test-utils'
import {beforeEach,it,expect,vi} from 'vitest'
import SimulationReview from './SimulationReview.vue'
import {getSimulationTrades,linkSimulationTradePrediction,unlinkSimulationTradePrediction} from '../../api/simulation'
import {prediction,predictionHistory} from '../../api/predictions'
import {verificationHistory} from '../../api/verifications'
import {summaries} from '../../api/market'
import type {PredictionRecord} from '../../api/predictions'
import type {Trade} from '../../components/userTools'

vi.mock('../../api/simulation',()=>({
 getSimulationTrades:vi.fn(),
 linkSimulationTradePrediction:vi.fn(),
 unlinkSimulationTradePrediction:vi.fn(),
}))
vi.mock('../../api/predictions',()=>({prediction:vi.fn(),predictionHistory:vi.fn()}))
vi.mock('../../api/verifications',()=>({verificationHistory:vi.fn()}))
vi.mock('../../api/market',()=>({summaries:vi.fn(async()=>[])}))
const stubRouterLink={template:'<a><slot/></a>'}

const PREDICTION_ID='33333333-3333-3333-3333-333333333333'
const LATE_PREDICTION_ID='55555555-5555-5555-5555-555555555555'
const trade:Trade={seq:1,id:'SH600030',date:'2026-12-16',qty:100,price:1010,fee:500,note:'首笔',voided:false,
 tradeSource:'MANUAL',
 prediction:{predictionId:PREDICTION_ID,originDate:'2026-12-15',modelVersionId:'44444444-4444-4444-4444-444444444444',reason:'看好后市',recordedAt:'2026-12-16T02:00:00Z'}}
const record={predictionId:PREDICTION_ID,instrumentId:'SH600030',modelId:'44444444-4444-4444-4444-444444444444',hidden:false,state:'SUCCEEDED',horizon:5,createdAt:'2026-12-15T10:00:00Z',
 modelSnapshot:{artifactId:'transformer-s3-test',revision:3},
 snapshot:{input:{originDate:'2026-12-15',originRawClose:'10.00'},prediction:{points:[1,2,3,4,5].map(step=>({step,targetDate:`2026-12-${15+step}`,ratio:'1.01',referencePrice:'10.10'}))}}} as unknown as PredictionRecord
const lateRecord={...record,predictionId:LATE_PREDICTION_ID,createdAt:'2026-12-18T10:00:00Z',
 snapshot:{input:{originDate:'2026-12-18',originRawClose:'10.40'},prediction:{points:[1,2,3,4,5].map(step=>({step,targetDate:`2026-12-${18+step}`,ratio:'1.01',referencePrice:'10.50'}))}}} as unknown as PredictionRecord

function verification(verified=2,id=PREDICTION_ID){
 const states=['VERIFIED','VERIFIED','VERIFIED','VERIFIED','VERIFIED'].map((s,i)=>i<verified?s:'WAITING')
 const errors=[
  {normalizedAbsoluteError:'0.01',baselineNormalizedAbsoluteError:'0.05'},
  {normalizedAbsoluteError:'0.02',baselineNormalizedAbsoluteError:'0.06'},
  {normalizedAbsoluteError:'0.01',baselineNormalizedAbsoluteError:'0.03'},
  {normalizedAbsoluteError:'0.02',baselineNormalizedAbsoluteError:'0.04'},
  {normalizedAbsoluteError:'0.01',baselineNormalizedAbsoluteError:'0.02'},
 ]
 const points=states.map((state,i)=>({step:i+1,targetDate:`2026-12-${16+i}`,state,referencePrice:'10.10',
  actualPrice:state==='VERIFIED'?(i===0?'10.50':'10.60'):null,signedError:state==='VERIFIED'?'-0.40':null,absoluteError:state==='VERIFIED'?'0.40':null,
  ...(state==='VERIFIED'?errors[i]:{})}))
 return {predictionId:id,page:1,size:20,total:verified?1:0,cutoffDate:'2026-12-17',expectedPoints:points,
  currentVersionId:verified?'v1':null,current:verified?{verificationVersionId:'v1',dueThrough:'2026-12-17',result:{state:verified>=5?'COMPLETE':'PARTIAL',verifiedCount:verified,points}}:null,items:[],latestAttempt:null} as any
}

beforeEach(()=>{
 sessionStorage.clear()
 vi.mocked(getSimulationTrades).mockReset()
 vi.mocked(linkSimulationTradePrediction).mockReset()
 vi.mocked(unlinkSimulationTradePrediction).mockReset()
 vi.mocked(prediction).mockReset()
 vi.mocked(predictionHistory).mockReset()
 vi.mocked(verificationHistory).mockReset()
 vi.mocked(summaries).mockResolvedValue([{instrumentId:'SH600030',displayName:'中信证券',displayNameVerified:true,state:'AVAILABLE',close:'10.60',asOf:'2026-12-17'}] as any)
})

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
 expect(w.get('[data-test="review-pnl-formula"]').text()).toContain('净现金流 -1,015.00 元')
 expect(w.get('[data-test="review-progress"]').text()).toContain('已核验 2/5 天')
 expect(w.get('[data-test="review-trades"]').text()).toContain('买入 100 股')
 expect(w.get('[data-test="stat-linked-predictions"]').text()).toBe('1 条')
 expect(w.get('[data-test="stat-linked-trades"]').text()).toBe('1 笔')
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

it('shows unlinked trades list on first screen and lets user link a candidate prediction',async()=>{
 const unlinkedRows:Trade[]=[
  {seq:1,id:'SH600030',date:'2026-12-16',qty:100,price:1010,fee:500,voided:false,tradeSource:'MANUAL'},
  {seq:2,id:'SH600030',date:'2026-12-17',qty:100,price:1020,fee:500,voided:false,tradeSource:'MANUAL'},
  {seq:3,id:'SH600030',date:'2026-12-18',qty:-100,price:1060,fee:500,voided:false,tradeSource:'ORDER',orderCreatedAt:'2026-12-18T01:00:00Z',filledAt:'2026-12-18T01:30:00Z'},
 ]
 vi.mocked(getSimulationTrades).mockResolvedValue(unlinkedRows)
 vi.mocked(predictionHistory).mockResolvedValue({items:[lateRecord,record],total:2,page:1,size:20})
 vi.mocked(verificationHistory).mockImplementation(async(id:string)=>verification(id===PREDICTION_ID?5:0,id))
 vi.mocked(prediction).mockResolvedValue(record)
 vi.mocked(linkSimulationTradePrediction).mockResolvedValue([
  {...unlinkedRows[0]!,prediction:{predictionId:PREDICTION_ID,originDate:'2026-12-15',modelVersionId:'44444444-4444-4444-4444-444444444444',reason:'复盘关联预测',recordedAt:'2026-12-20T02:00:00Z',predictionCreatedAt:'2026-12-15T10:00:00Z',linkKind:'BASIS'}},
  unlinkedRows[1]!,
  unlinkedRows[2]!,
 ])
 const w=mount(SimulationReview,{props:{owner:'u1'},attachTo:document.body,global:{stubs:{RouterLink:stubRouterLink}}})
 await flushPromises()
 expect(w.get('[data-test="unlinked-heading"]').text()).toBe('3 笔交易待关联')
 expect(w.findAll('[data-test="unlinked-trade-row"]')).toHaveLength(3)
 expect(vi.mocked(prediction)).not.toHaveBeenCalled()

 // 点击第一笔关联预测，检查候选排序：交易依据排在事后对照前
 await w.get('[data-test="link-trade-1"]').trigger('click')
 await flushPromises()
 const modal=document.body.querySelector('[data-test="link-prediction-modal"]')!
 expect(modal).toBeTruthy()
 const items=modal.querySelectorAll('[data-test="candidate-prediction-item"]')
 expect(items).toHaveLength(2)
 expect(items[0]!.textContent).toContain('交易依据')
 expect(items[0]!.textContent).toContain('已核验 5/5 天')
 expect(items[1]!.textContent).toContain('事后对照')

 ;(modal.querySelector('[data-test="confirm-link-btn"]') as HTMLButtonElement).click()
 await flushPromises()
 expect(vi.mocked(linkSimulationTradePrediction)).toHaveBeenCalledWith({seq:1,predictionId:PREDICTION_ID,reason:undefined})
 expect(w.get('[data-test="unlinked-heading"]').text()).toBe('2 笔交易待关联')
 expect(w.get('[data-test="stat-linked-predictions"]').text()).toBe('1 条')
 expect(w.get('[data-test="stat-linked-trades"]').text()).toBe('1 笔')
 w.unmount()
})

it('shows empty state only when ledger has zero active trades',async()=>{
 vi.mocked(getSimulationTrades).mockResolvedValue([])
 const w=mount(SimulationReview,{props:{owner:'u1'},global:{stubs:{RouterLink:stubRouterLink}}})
 await flushPromises()
 expect(w.find('[data-test="review-empty"]').exists()).toBe(true)
 w.unmount()
})

it('unlinks a trade with confirmation and merges multi-trade groups without double counting',async()=>{
 const t1:Trade={seq:1,id:'SH600030',date:'2026-12-16',qty:100,price:1000,fee:500,voided:false,
  prediction:{predictionId:PREDICTION_ID,originDate:'2026-12-15',modelVersionId:'44444444-4444-4444-4444-444444444444',reason:'买入依据',recordedAt:'2026-12-16T02:00:00Z',linkKind:'BASIS'}}
 const t2:Trade={seq:2,id:'SH600030',date:'2026-12-18',qty:-100,price:1060,fee:500,voided:false,
  prediction:{predictionId:PREDICTION_ID,originDate:'2026-12-15',modelVersionId:'44444444-4444-4444-4444-444444444444',reason:'卖出复盘',recordedAt:'2026-12-18T02:00:00Z',linkKind:'BASIS'}}
 vi.mocked(getSimulationTrades).mockResolvedValue([t1,t2])
 vi.mocked(prediction).mockResolvedValue(record)
 vi.mocked(verificationHistory).mockResolvedValue(verification(5))
 vi.mocked(unlinkSimulationTradePrediction).mockResolvedValue([{...t1,prediction:null},t2])
 const w=mount(SimulationReview,{props:{owner:'u1'},global:{stubs:{RouterLink:stubRouterLink}}})
 await flushPromises()
 expect(w.findAll('[data-test="review-card"]')).toHaveLength(1)
 expect(w.get('[data-test="stat-linked-predictions"]').text()).toBe('1 条')
 expect(w.get('[data-test="stat-linked-trades"]').text()).toBe('2 笔')
 // 已清仓：106000 - 100000 - 1000 = +5000 分 = +50.00 元
 expect(w.get('[data-test="review-sim-pnl"]').text()).toBe('+50.00 元')
 await w.get('[data-test="unlink-trade-1"]').trigger('click')
 await w.get('[data-test="confirm-unlink-1"]').trigger('click')
 await flushPromises()
 expect(vi.mocked(unlinkSimulationTradePrediction)).toHaveBeenCalledWith(1)
 expect(w.get('[data-test="stat-unlinked-count"]').text()).toBe('1 笔')
 expect(w.get('[data-test="stat-linked-trades"]').text()).toBe('1 笔')
 w.unmount()
})
