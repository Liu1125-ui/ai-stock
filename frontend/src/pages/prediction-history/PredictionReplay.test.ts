import {mount,flushPromises} from '@vue/test-utils'
import {afterEach,beforeEach,it,expect,vi} from 'vitest'
import {nextTick} from 'vue'
import PredictionReplay from './PredictionReplay.vue'
import {predictionHistory} from '../../api/predictions'
import {verificationHistory} from '../../api/verifications'
import type {PredictionRecord} from '../../api/predictions'

vi.mock('../../api/predictions',()=>({predictionHistory:vi.fn()}))
vi.mock('../../api/verifications',()=>({verificationHistory:vi.fn()}))
const ROOT='33333333-3333-3333-3333-333333333333'
const OTHER='55555555-5555-5555-5555-555555555555'
function record(id:string,origin='2026-12-15'):PredictionRecord{
 return {predictionId:id,operationId:'op',modelId:'m',instrumentId:'SH600030',horizon:5,state:'SUCCEEDED',errorCode:null,hidden:false,
  createdAt:'2026-12-16T01:30:00Z',expiresAt:'2026-12-16T01:33:00Z',modelSnapshot:{artifactId:'transformer-s3-test',revision:3,manifestHash:'h',checkpointHash:'c',manifest:{trainingCutoff:'2023-12-31'}},
  snapshot:{input:{inputVersionId:'in',rawVersionId:'raw',inputHash:'ih',rawContentHash:'rh',originDate:origin,originRawClose:'10.00'},
   prediction:{publicationRevision:3,referenceBasis:'ORIGIN_SHARE_BASIS',points:[1,2,3,4,5].map(step=>({step,targetDate:`2026-12-${15+step}`,ratio:'1.01',referencePrice:'10.10'}))}}} as unknown as PredictionRecord
}
function history(id:string,verified:boolean){
 const points=[
  {step:1,targetDate:'2026-12-16',state:'VERIFIED',referencePrice:'10.10',actualPrice:'10.50',signedError:'-0.40',absoluteError:'0.40'},
  {step:2,targetDate:'2026-12-17',state:verified?'VERIFIED':'WAITING',referencePrice:'10.10',actualPrice:verified?'10.60':null,signedError:verified?'-0.50':null,absoluteError:verified?'0.50':null},
  {step:3,targetDate:'2026-12-18',state:verified?'MISSING':'WAITING',referencePrice:'10.10',actualPrice:null,signedError:null,absoluteError:null},
  {step:4,targetDate:'2026-12-19',state:'WAITING',referencePrice:'10.10',actualPrice:null,signedError:null,absoluteError:null},
  {step:5,targetDate:'2026-12-22',state:'WAITING',referencePrice:'10.10',actualPrice:null,signedError:null,absoluteError:null},
 ]
 return {predictionId:id,page:1,size:20,total:verified?1:0,cutoffDate:'2026-12-17',expectedPoints:points,
  currentVersionId:verified?'v1':null,current:verified?{verificationVersionId:'v1',dueThrough:'2026-12-17',result:{state:'PARTIAL',verifiedCount:2,points}}:null,items:[],latestAttempt:null}
}

beforeEach(()=>{
 vi.useFakeTimers({toFake:['setInterval','clearInterval']})
 vi.mocked(predictionHistory).mockReset();vi.mocked(verificationHistory).mockReset()
})
afterEach(()=>{vi.useRealTimers()})

async function openWithRecord(){
 vi.mocked(predictionHistory).mockResolvedValue({items:[record(ROOT),record(OTHER)],total:2,page:1,size:20} as any)
 vi.mocked(verificationHistory).mockImplementation(async(id:string)=>history(id,id===ROOT) as any)
 const w=mount(PredictionReplay,{props:{names:new Map([['SH600030','福耀玻璃']])}})
 await w.get('.toggle').trigger('click')
 await flushPromises()
 return w
}

it('lists only verified own records and never renders future actual values before they are revealed',async()=>{
 const w=await openWithRecord()
 const options=w.get('[data-test="replay-select"]').findAll('option')
 expect(options).toHaveLength(2)
 expect(options[1]!.text()).toContain('福耀玻璃')
 expect(options[1]!.text()).toContain('已核验 2/5')
 expect(w.text()).not.toContain(OTHER)
 await w.get('[data-test="replay-select"]').setValue(ROOT)
 await nextTick()
 // 已揭示 0 日：只显示原点与预测参考价，不出现任何实际价格或误差。
 expect(w.get('[data-test="replay-origin"]').text()).toContain('2026-12-15')
 expect(w.get('[data-test="replay-origin"]').text()).toContain('10.00')
 expect(w.findAll('[data-test="replay-row"]')).toHaveLength(0)
 expect(w.text()).not.toContain('10.50')
 expect(w.text()).not.toContain('10.60')
 expect(w.text()).not.toContain('0.40')
 // 第 1 日揭示：只出现第 1 日实际值。
 await vi.advanceTimersByTimeAsync(900);await nextTick()
 let rows=w.findAll('[data-test="replay-row"]')
 expect(rows).toHaveLength(1)
 expect(rows[0]!.text()).toContain('10.50')
 expect(rows[0]!.text()).toContain('-0.40')
 expect(w.text()).not.toContain('10.60')
 // 第 2 日揭示。
 await vi.advanceTimersByTimeAsync(900);await nextTick()
 rows=w.findAll('[data-test="replay-row"]')
 expect(rows).toHaveLength(2)
 expect(rows[1]!.text()).toContain('10.60')
 // 暂停后时间推进不再揭示；上一步撤回第 2 日；缺失日留空。
 await w.get('[data-test="replay-toggle"]').trigger('click')
 await vi.advanceTimersByTimeAsync(3000);await nextTick()
 expect(w.findAll('[data-test="replay-row"]')).toHaveLength(2)
 await w.get('[data-test="replay-prev"]').trigger('click');await nextTick()
 expect(w.findAll('[data-test="replay-row"]')).toHaveLength(1)
 expect(w.text()).not.toContain('10.60')
 await w.get('[data-test="replay-toggle"]').trigger('click')
 await vi.advanceTimersByTimeAsync(1800);await nextTick()
 rows=w.findAll('[data-test="replay-row"]')
 expect(rows).toHaveLength(3)
 expect(rows[2]!.text()).toContain('行情缺失，留空')
 expect(rows[2]!.text()).not.toContain('10.50')
 // 重播从头开始，回到只显示原点。
 await w.get('[data-test="replay-restart"]').trigger('click');await nextTick()
 expect(w.findAll('[data-test="replay-row"]')).toHaveLength(0)
 expect(w.text()).not.toContain('10.50')
 await vi.advanceTimersByTimeAsync(900);await nextTick()
 expect(w.findAll('[data-test="replay-row"]')).toHaveLength(1)
 w.unmount()
})

it('shows an explicit empty state when no record has verified results',async()=>{
 vi.mocked(predictionHistory).mockResolvedValue({items:[record(OTHER)],total:1,page:1,size:20} as any)
 vi.mocked(verificationHistory).mockResolvedValue(history(OTHER,false) as any)
 const w=mount(PredictionReplay)
 await w.get('.toggle').trigger('click')
 await flushPromises()
 expect(w.find('[data-test="replay-empty"]').exists()).toBe(true)
 expect(w.find('[data-test="replay-select"]').exists()).toBe(false)
 w.unmount()
})

it.each([1,4,5])('reveals only available prices for %i verified days, including after pause, back and restart',async count=>{
 const h=history(ROOT,true)
 h.current!.result.verifiedCount=count
 h.current!.result.points.forEach((p,i)=>{
  p.state=i<count?'VERIFIED':'WAITING'
  p.actualPrice=i<count?'12.0'+i:null
 })
 vi.mocked(predictionHistory).mockResolvedValue({items:[record(ROOT)],total:1,page:1,size:20} as any)
 vi.mocked(verificationHistory).mockResolvedValue(h as any)
 const w=mount(PredictionReplay)
 try{
  await w.get('.toggle').trigger('click')
  await flushPromises()
  await w.get('[data-test="replay-select"]').setValue(ROOT)
  const verify=(step:number)=>{
   expect(w.findAll('[data-test="replay-row"]')).toHaveLength(step)
   for(let i=0;i<5;i++)expect(w.text().includes('12.0'+i)).toBe(i<Math.min(step,count))
  }
  const tick=async(ms:number)=>{await vi.advanceTimersByTimeAsync(ms);await nextTick()}
  verify(0)
  await tick(900);verify(1)
  await w.get('[data-test="replay-toggle"]').trigger('click')
  await tick(1800);verify(1)
  await w.get('[data-test="replay-toggle"]').trigger('click')
  await tick(2700);verify(4)
  await tick(900);verify(5)
  await w.get('[data-test="replay-prev"]').trigger('click');verify(4)
  await w.get('[data-test="replay-restart"]').trigger('click');verify(0)
 }finally{w.unmount()}
})
