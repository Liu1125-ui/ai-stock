import {request} from '../../api/auth'
vi.mock('../../api/auth',()=>({request:vi.fn().mockRejectedValue({status:404})}))
import {mount,flushPromises} from '@vue/test-utils'
import {it,expect,vi} from 'vitest'
import PredictionScorecard from './PredictionScorecard.vue'
import {predictionHistory} from '../../api/predictions'
import {verificationHistory} from '../../api/verifications'
vi.mock('../../api/predictions',()=>({predictionHistory:vi.fn()}))
vi.mock('../../api/verifications',()=>({verificationHistory:vi.fn()}))
const rec={predictionId:'id',instrumentId:'SH600030',state:'SUCCEEDED',horizon:5,modelSnapshot:{artifactId:'v',revision:1},snapshot:{input:{originRawClose:'100'}}}
const list={items:[rec],page:1,total:1,size:10}
it('loads only on demand and stops after close',async()=>{
 let resolve!:(v:any)=>void
 vi.mocked(predictionHistory).mockReturnValueOnce(new Promise(r=>resolve=r))
 const wrapper=mount(PredictionScorecard)
 expect(predictionHistory).not.toHaveBeenCalled()
 await wrapper.get('button').trigger('click')
 await wrapper.get('button').trigger('click')
 resolve(list)
 await flushPromises()
 expect(verificationHistory).not.toHaveBeenCalled()
})
it('shows partial failure and retries, with no network when filtering',async()=>{
 vi.mocked(predictionHistory).mockResolvedValue(list as any)
 vi.mocked(verificationHistory).mockRejectedValueOnce(new Error()).mockResolvedValueOnce({predictionId:'id',current:{result:{points:[{
 state:'VERIFIED',step:1,targetDate:new Date().toISOString().slice(0,10),actualPrice:'110',referencePrice:'109',directionHit:true}]}}} as any)
 const wrapper=mount(PredictionScorecard)
 await wrapper.get('button').trigger('click')
 await flushPromises()
 expect(wrapper.text()).toContain('读取失败')
 await wrapper.get('[data-retry]').trigger('click')
 await flushPromises()
 expect(wrapper.text()).toContain('1.00%')
 await wrapper.get('[aria-label="预测天数"]').setValue('2')
 expect(wrapper.text()).toContain('暂无')
 expect(verificationHistory).toHaveBeenCalledTimes(2)
})

it('shows T+1..T+5 breakdown with valid sample counts and marks incomplete pagination',async()=>{
 const today=new Date().toISOString().slice(0,10)
 const base={state:'VERIFIED',targetDate:today,referencePrice:'109',directionHit:true}
 vi.mocked(predictionHistory).mockResolvedValue(list as any)
 vi.mocked(verificationHistory).mockResolvedValue({predictionId:'id',current:{result:{points:[
  {...base,step:1,actualPrice:'110'},{...base,step:3,actualPrice:'108'},
 ]}}} as any)
 const wrapper=mount(PredictionScorecard)
 await wrapper.get('button').trigger('click')
 await flushPromises()
 const table=wrapper.get('[data-test="scorecard-by-step"]')
 const rows=table.findAll('tbody tr')
 expect(rows).toHaveLength(5)
 expect(rows[0]!.text()).toContain('T+1')
 expect(rows[0]!.get('[data-test="step-count"]').text()).toBe('1')
 expect(rows[1]!.get('[data-test="step-count"]').text()).toBe('0')
 expect(rows[2]!.get('[data-test="step-count"]').text()).toBe('1')
 expect(rows[3]!.get('[data-test="step-count"]').text()).toBe('0')
 expect(rows[2]!.text()).toContain('8.00%')
 expect(wrapper.text()).toContain('有效样本数')
 expect(wrapper.text()).toContain('同一批同时具备两种误差')
 wrapper.unmount()
 // 分页读取失败时标注统计不完整及来源
 vi.mocked(predictionHistory).mockRejectedValueOnce(new Error('page2 failed'))
 const second=mount(PredictionScorecard)
 await second.get('button').trigger('click')
 await flushPromises()
 expect(second.get('[data-test="scorecard-incomplete"]').text()).toContain('分页读取失败')
 expect(second.get('[data-test="scorecard-incomplete"]').text()).toContain('统计不完整')
 second.unmount()
})

it('reads all visible pages so early qualifying records are not lost to a recent-50 cap',async()=>{
 const today=new Date().toISOString().slice(0,10)
 const rows=Array.from({length:60},(_,index)=>{
  const n=index+1
  return {predictionId:'p'+n,instrumentId:n<=10?'SH600001':'SH600002',state:'SUCCEEDED',horizon:n<=10?5:1,
   hidden:false,modelSnapshot:{artifactId:'v',revision:1},snapshot:{input:{originRawClose:'100'}}}
 })
 vi.mocked(predictionHistory).mockImplementation(async (page=1)=>({items:rows.slice((page-1)*10,page*10),page,total:60,size:10}) as any)
 vi.mocked(verificationHistory).mockImplementation(async (id:string)=>({predictionId:id,current:{result:{points:[{
  state:'VERIFIED',step:1,targetDate:today,actualPrice:'110',referencePrice:'109',directionHit:true}]}}} as any))
 const wrapper=mount(PredictionScorecard)
 try{
  await wrapper.get('button').trigger('click')
  await flushPromises()
  expect(predictionHistory).toHaveBeenCalledTimes(6)
  expect(verificationHistory).toHaveBeenCalledTimes(10)
  expect(wrapper.text()).toContain('已读取本人全部 60 条可见预测')
  expect(wrapper.text()).not.toContain('上限 50 条')
  expect(wrapper.find('[data-test="scorecard-by-step"] tbody tr').text()).toContain('T+1')
  expect(wrapper.text()).toContain('10 个有效样本')
 }finally{wrapper.unmount()}
})
it('filters dates and pending fallback points by step without counting future days',async()=>{
 const today=new Date(Date.now()+8*3600000).toISOString().slice(0,10)
 const other={...rec,predictionId:'other',snapshot:{...rec.snapshot,prediction:{points:[{step:2,targetDate:today},{step:3,targetDate:'2099-12-31'}]}}}
 vi.mocked(predictionHistory).mockResolvedValue({...list,items:[rec,other],total:2} as any)
 vi.mocked(verificationHistory).mockImplementation(async id=>({predictionId:id,expectedPoints:[],current:id==='id'?{result:{points:[{step:1,targetDate:today,state:'VERIFIED',referencePrice:'100',actualPrice:'101'}]}}:null} as any))
 const wrapper=mount(PredictionScorecard)
 await wrapper.get('button').trigger('click')
 await flushPromises()
 expect(wrapper.text()).toContain('不同目标日期 1 个、待核验点 1 个')
 await wrapper.get('[aria-label="预测天数"]').setValue('2')
 expect(wrapper.text()).toContain('不同目标日期 0 个、待核验点 1 个')
 await wrapper.get('[aria-label="预测天数"]').setValue('1')
 expect(wrapper.text()).toContain('不同目标日期 1 个、待核验点 0 个')
})

it('uses weighted server groups in one request without reading individual records',async()=>{
 const date=new Date().toISOString().slice(0,10)
 const key={stock:'SH600030',version:'v',step:1,date}
 const totals={count:3,modelSum:.03,baseSum:.09,wins:3,directions:3,hits:3,pending:0}
 vi.mocked(request).mockResolvedValueOnce({scanned:5,failed:0,groups:[
  {key,totals},{key:{...key,step:2},totals:{...totals,count:1,modelSum:.05,baseSum:.03,wins:0,hits:0,directions:1,pending:1}}
 ]})
 const before=vi.mocked(predictionHistory).mock.calls.length
 const wrapper=mount(PredictionScorecard)
 await wrapper.get('button').trigger('click')
 await flushPromises()
 expect(wrapper.text()).toContain('有效点 4 个、不同目标日期 1 个、待核验点 1 个')
 expect(wrapper.text()).toContain('2.00%')
 expect(wrapper.text()).toContain('3.00%')
 expect(vi.mocked(predictionHistory).mock.calls.length).toBe(before)
})
