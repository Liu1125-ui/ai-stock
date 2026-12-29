import {mount,flushPromises} from '@vue/test-utils'
import {it,expect,vi,beforeEach} from 'vitest'
import ElementPlus from 'element-plus'
import {createPinia,setActivePinia} from 'pinia'
import {useAuthStore} from '../../stores/auth'
import HistoryPage from './HistoryPage.vue'
import * as api from '../../api/predictions'
import {summaries} from '../../api/market'
vi.mock('../../api/market',()=>({summaries:vi.fn()}))
beforeEach(()=>{vi.mocked(summaries).mockResolvedValue([])})
vi.mock('../../api/predictions',()=>({predictionHistory:vi.fn(),prediction:vi.fn(),hidePrediction:vi.fn(),predictionFailure:()=> '未完成'}))
const routeQuery=vi.hoisted(()=>({predictionId:undefined as string|undefined}));
vi.mock('vue-router',()=>({useRoute:()=>({query:routeQuery})}));
const record={predictionId:'one',operationId:'op',modelId:'model',instrumentId:'SH600030',horizon:5,state:'FAILED',errorCode:'MODEL_NOT_PUBLISHED',hidden:false,createdAt:'2026-10-05',expiresAt:'2026-10-05',modelSnapshot:{artifactId:'fixture-one',manifestHash:'a',checkpointHash:'b',revision:1,manifest:{trainingCutoff:'2023-12-31'}},snapshot:null} as api.PredictionRecord
beforeEach(()=>{vi.clearAllMocks();routeQuery.predictionId=undefined;setActivePinia(createPinia());useAuthStore().profile={userId:'user-one',role:'USER'} as never;vi.mocked(api.predictionHistory).mockResolvedValue({items:[record,{...record,predictionId:'two',instrumentId:'SH600276',modelSnapshot:{...record.modelSnapshot,artifactId:'fixture-two'}}],total:2,page:1,size:20})})
it('keeps the latest selected detail when older responses arrive late',async()=>{let first!:(r:api.PredictionRecord)=>void;vi.mocked(api.prediction).mockImplementation(id=>id==='one'?new Promise(resolve=>{first=resolve}):Promise.resolve({...record,predictionId:'two',modelSnapshot:{...record.modelSnapshot,artifactId:'fixture-two'}}));const w=mount(HistoryPage,{global:{plugins:[ElementPlus]}});await flushPromises();const buttons=w.findAll('button').filter(b=>b.text()==='查看详情');await buttons[0].trigger('click');await buttons[1].trigger('click');await flushPromises();first(record);await flushPromises();expect(w.find('details').text()).toContain('fixture-two');expect(w.find('details').text()).not.toContain('fixture-one');w.unmount()})
it('hides only the requested personal record and reloads its list',async()=>{vi.spyOn(window,'confirm').mockReturnValue(true);vi.mocked(api.hidePrediction).mockResolvedValue({...record,hidden:true});const w=mount(HistoryPage,{global:{plugins:[ElementPlus]}});await flushPromises();await w.findAll('button').find(b=>b.text()==='隐藏')!.trigger('click');await flushPromises();expect(api.hidePrediction).toHaveBeenCalledWith('one');expect(api.predictionHistory).toHaveBeenCalledTimes(2);w.unmount();vi.restoreAllMocks()})

it('opens the owner checked original prediction from an analysis link',async()=>{const id='11111111-1111-4111-8111-111111111111';routeQuery.predictionId=id;vi.mocked(api.prediction).mockResolvedValue({...record,predictionId:id});const w=mount(HistoryPage,{global:{plugins:[ElementPlus]}});await flushPromises();expect(api.prediction).toHaveBeenCalledWith(id);expect(w.find('details').exists()).toBe(true);w.unmount()})
it('does not use malformed deep link as a prediction identifier',async()=>{routeQuery.predictionId='bad';const w=mount(HistoryPage,{global:{plugins:[ElementPlus]}});await flushPromises();expect(api.prediction).not.toHaveBeenCalled();w.unmount()})

it('keeps the open prediction when the list and detail refresh fail',async()=>{
 vi.mocked(api.prediction).mockResolvedValueOnce(record).mockRejectedValueOnce(new Error('detail offline'))
 const initialList={items:[record],total:1,page:1,size:20}
 vi.mocked(api.predictionHistory).mockReset().mockResolvedValueOnce(initialList).mockRejectedValueOnce(new Error('list offline'))
 const w=mount(HistoryPage,{global:{plugins:[ElementPlus]}})
 try{
  await flushPromises()
  await w.findAll('button').find(button=>button.text()==='查看详情')!.trigger('click')
  await flushPromises()
  await w.findAll('button').find(button=>button.text()==='刷新记录')!.trigger('click')
  await flushPromises()
  expect(w.find('details').text()).toContain('fixture-one')
  expect(w.text()).toContain('读取预测记录失败')
  expect(w.text()).toContain('读取预测详情失败')
 }finally{w.unmount()}
})

it('shows verified Chinese names for successful and failed history entries',async()=>{
 vi.mocked(api.predictionHistory).mockResolvedValue({items:[
  {...record,instrumentId:'SH600519',state:'SUCCEEDED'},
  {...record,predictionId:'two',instrumentId:'SH600276'},
  {...record,predictionId:'three',instrumentId:'SH600276'},
  {...record,predictionId:'four',instrumentId:'SH600030'},
 ],total:4,page:1,size:20})
 vi.mocked(summaries).mockResolvedValue([
  {instrumentId:'SH600519',displayName:'贵州茅台',displayNameVerified:true},
  {instrumentId:'SH600276',displayName:'恒瑞医药',displayNameVerified:true},
  {instrumentId:'SH600030',displayName:'SH600030',displayNameVerified:false},
 ] as Awaited<ReturnType<typeof summaries>>)
 const w=mount(HistoryPage,{global:{plugins:[ElementPlus]}})
 try{
  await flushPromises()
  expect(summaries).toHaveBeenCalledOnce()
  expect(summaries).toHaveBeenCalledWith(['SH600519','SH600276','SH600030'])
  expect(w.findAll('.history-list strong').map(node=>node.text())).toEqual([
   '贵州茅台（SH600519） · 5交易日','恒瑞医药（SH600276） · 5交易日','恒瑞医药（SH600276） · 5交易日','SH600030 · 5交易日',
  ])
 }finally{w.unmount()}
})

it('keeps loading, failure, retry and result directly after the selected record',async()=>{
 let fail!:(error:Error)=>void
 vi.mocked(api.prediction).mockImplementationOnce(()=>new Promise((_,reject)=>{fail=reject})).mockResolvedValueOnce(record)
 const w=mount(HistoryPage,{global:{plugins:[ElementPlus]}})
 await flushPromises()
 const row=w.get('.record-row')
 await row.get('button').trigger('click')
 const panel=()=>w.get('.record-row + .detail-row')
 expect(panel().text()).toContain('正在读取详情…')
 fail(new Error('读取超时'))
 await flushPromises()
 expect(panel().text()).toContain('读取超时')
 await panel().get('button').trigger('click')
 await flushPromises()
 expect(api.prediction).toHaveBeenNthCalledWith(2,'one')
 expect(panel().get('details').text()).toContain('fixture-one')
 expect(panel().text()).not.toContain('读取超时')
 await row.get('button').trigger('click')
 expect(w.find('details').exists()).toBe(false)
 w.unmount()
})

it('renders saved timestamps in Shanghai time across midnight',async()=>{
  vi.mocked(api.predictionHistory).mockResolvedValue({total:1,page:1,size:10,items:[{...record,createdAt:'2026-12-18T23:52:00Z'}]})
  const w=mount(HistoryPage,{global:{plugins:[ElementPlus]}})
  await flushPromises()
  expect(w.get('time[datetime="2026-12-18T23:52:00Z"]').text()).toContain('2026年12月19日 07:52')
  w.unmount()
})

it('places prediction detail before the optional collapsed comparison fold and preserves pinned baseline across switches',async()=>{
 const mk=(id:string,price:string):api.PredictionRecord=>({
  ...record,predictionId:id,horizon:1,state:'SUCCEEDED',errorCode:null,
  snapshot:{
   input:{originDate:'2026-12-11',originRawClose:'25.00',rawVersionId:'v1',inputVersionId:'i1'},
   prediction:{referenceBasis:'ORIGIN_SHARE_BASIS',publicationRevision:'1',points:[{step:1,targetDate:'2026-12-12',referencePrice:price,low:'24.00',high:'26.00'}]},
  } as never,
 })
 const a=mk('one','25.10'),b=mk('two','25.80')
 vi.mocked(api.predictionHistory).mockResolvedValue({items:[a,b],total:2,page:1,size:20})
 vi.mocked(api.prediction).mockImplementation(async id=>id==='one'?a:b)
 const w=mount(HistoryPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,VerificationPanel:true,ExplanationPanel:true,PredictionChart:true}}})
 await flushPromises()
 await w.findAll('button').filter(btn=>btn.text()==='查看详情')[0]!.trigger('click')
 await flushPromises()
 const fold=w.get('[data-test="history-compare-fold"]')
 expect(fold.get('.compare-toggle').attributes('aria-expanded')).toBe('false')
 expect(fold.text()).toContain('对比两条预测记录（可选）')
 await fold.get('.compare-toggle').trigger('click')
 await fold.get('[data-pin-result]').trigger('click')
 await w.findAll('button').filter(btn=>btn.text()==='查看详情')[0]!.trigger('click')
 await flushPromises()
 expect(w.get('[data-test="history-compare-fold"]').text()).toContain('25.80')
 w.unmount()
})
