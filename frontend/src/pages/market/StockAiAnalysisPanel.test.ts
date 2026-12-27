import {mount,flushPromises} from '@vue/test-utils'
import {beforeEach,it,expect,vi} from 'vitest'
import {createPinia} from 'pinia'
import {useAuthStore} from '../../stores/auth'
import Panel from './StockAiAnalysisPanel.vue'
import * as api from '../../api/analyses'
vi.mock('../../api/analyses',()=>({analyses:vi.fn(),generateAnalysis:vi.fn(),predictionOptions:vi.fn()}))
const props={instrumentId:'SH600030',rangeFrom:'2026-07-07',rangeTo:'2026-10-07',marketVersionId:'v',hasBars:true}
const empty=()=>({configured:true,items:[],latestAttempt:null,total:0,page:1})
const saved=()=>({...empty(),items:[{analysisId:'a',createdAt:'now',context:{marketVersionId:'v',from:props.rangeFrom,to:props.rangeTo,facts:{AS_OF:'2026-09-30',STOCK:'SH600030'},providerModel:'test',promptVersion:'v1',provider:'baostock',priceBasis:'RAW',formulaVersion:'tech-v1'},paragraphs:[{kind:'overview',text:'行情截止于2026-09-30。',refs:['AS_OF']}]}]})
function mounted(){const p=createPinia(),auth=useAuthStore(p);auth.profile={userId:'u'} as any;return {auth,w:mount(Panel,{props,global:{plugins:[p]}})}}
beforeEach(()=>{sessionStorage.clear();vi.resetAllMocks();vi.mocked(api.predictionOptions).mockResolvedValue({items:[{predictionId:"pred-a",originDate:"2026-09-30",createdAt:"2026-10-07T07:00:00Z",artifactId:"transformer",targetFrom:"2026-10-08",targetTo:"2026-10-14"}],total:1,page:1,size:10});vi.mocked(api.analyses).mockResolvedValue(empty());vi.mocked(api.generateAnalysis).mockResolvedValue({operationId:'op',state:'FAILED',analysisId:null,contextHash:'h',errorCode:'AI_SERVICE_FROZEN',leaseUntil:'later'})})
it('queries on entry and refresh but only generates on explicit click',async()=>{const {w}=mounted();await flushPromises();expect(api.generateAnalysis).not.toHaveBeenCalled();await w.get('[data-refresh]').trigger('click');await flushPromises();expect(api.generateAnalysis).not.toHaveBeenCalled();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();expect(api.generateAnalysis).toHaveBeenCalledTimes(1);expect(w.text()).toContain('服务已暂停');w.unmount()})
it('keeps saved analysis if refreshing fails',async()=>{vi.mocked(api.analyses).mockResolvedValueOnce(saved() as any).mockRejectedValueOnce(new Error('offline'));const {w}=mounted();await flushPromises();await w.get('[data-refresh]').trigger('click');await flushPromises();expect(w.text()).toContain('2026-09-30');expect(w.text()).toContain('查询失败');w.unmount()})
it('ignores late old stock and logged out responses',async()=>{let resolve!:(v:any)=>void;vi.mocked(api.analyses).mockReturnValueOnce(new Promise(r=>resolve=r));const {w,auth}=mounted();await w.setProps({instrumentId:'SH600000'});auth.profile=null;resolve(saved());await flushPromises();expect(w.text()).not.toContain('行情截止于2026-09-30');w.unmount()})
it('does not use a new operation after unknown network outcome',async()=>{vi.mocked(api.generateAnalysis).mockRejectedValue(new Error('lost'));const {w}=mounted();await flushPromises();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();const calls=vi.mocked(api.generateAnalysis).mock.calls;expect(calls).toHaveLength(2);expect(calls[1]![0].operationId).toBe(calls[0]![0].operationId);w.unmount()})
it('uses pure text and flags old version',async()=>{const s=saved();s.items[0]!.context.marketVersionId='old';s.items[0]!.paragraphs[0]!.text='<img src=x onerror=alert(1)>';vi.mocked(api.analyses).mockResolvedValue(s as any);const {w}=mounted();await flushPromises();expect(w.find('img').exists()).toBe(false);expect(w.text()).toContain('旧行情版本');w.unmount()})

it('loads own prediction choices without billing and sends only explicit selection',async()=>{const {w}=mounted();await flushPromises();expect(api.generateAnalysis).not.toHaveBeenCalled();await w.get('[data-testid="prediction-choice"]').setValue('pred-a');await flushPromises();expect(api.generateAnalysis).not.toHaveBeenCalled();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();expect(vi.mocked(api.generateAnalysis).mock.calls[0]![0].predictionId).toBe('pred-a');w.unmount()})
it('keeps pending original prediction after unknown response and disables replacement',async()=>{vi.mocked(api.generateAnalysis).mockRejectedValue(new Error('lost'));const {w}=mounted();await flushPromises();await w.get('[data-testid="prediction-choice"]').setValue('pred-a');await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();expect(w.get('[data-testid="prediction-choice"]').attributes('disabled')).toBeDefined();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();const calls=vi.mocked(api.generateAnalysis).mock.calls;expect(calls[1]![0]).toEqual(calls[0]![0]);w.unmount()})
it('can recover a running prediction absent from current candidates',async()=>{vi.mocked(api.analyses).mockResolvedValue({...empty(),latestAttempt:{operationId:'resume',state:'RUNNING',analysisId:null,contextHash:'h',errorCode:null,leaseUntil:'later',instrumentId:props.instrumentId,from:props.rangeFrom,to:props.rangeTo,marketVersionId:'old-v',predictionId:'old-pred'}});const {w}=mounted();await flushPromises();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();expect(vi.mocked(api.generateAnalysis).mock.calls[0]![0]).toMatchObject({operationId:'resume',marketVersionId:'old-v',predictionId:'old-pred'});w.unmount()})
it('candidate refresh failure keeps selection and blocks new referenced generation',async()=>{const {w}=mounted();await flushPromises();await w.get('[data-testid="prediction-choice"]').setValue('pred-a');vi.mocked(api.predictionOptions).mockRejectedValue(new Error('offline'));await w.get('[data-testid="refresh-predictions"]').trigger('click');await flushPromises();expect((w.get('[data-testid="prediction-choice"]').element as HTMLSelectElement).value).toBe('pred-a');expect(w.get('[data-testid="generate-analysis"]').attributes('disabled')).toBeDefined();await w.get('[data-testid="prediction-choice"]').setValue('');expect(w.get('[data-testid="generate-analysis"]').attributes('disabled')).toBeUndefined();w.unmount()})

it('retains original operation and prediction when only market version changes',async()=>{vi.mocked(api.generateAnalysis).mockRejectedValue(new Error('lost'));const {w}=mounted();await flushPromises();await w.get('[data-testid="prediction-choice"]').setValue('pred-a');await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();await w.setProps({marketVersionId:'new-version'});await flushPromises();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();const calls=vi.mocked(api.generateAnalysis).mock.calls;expect(calls[1]![0]).toEqual(calls[0]![0]);expect(calls[1]![0].predictionId).toBe('pred-a');w.unmount()})
it('keeps an eligible selection while browsing another candidate page',async()=>{vi.mocked(api.predictionOptions).mockResolvedValueOnce({items:[{predictionId:'pred-a',originDate:'2026-09-30',createdAt:'2026-10-07T07:00:00Z',artifactId:'model',targetFrom:'2026-10-08',targetTo:'2026-10-14'}],total:11,page:1,size:10}).mockResolvedValueOnce({items:[{predictionId:'pred-b',originDate:'2026-09-30',createdAt:'2026-10-07T07:00:00Z',artifactId:'model',targetFrom:'2026-10-08',targetTo:'2026-10-14'}],total:11,page:2,size:10});const {w}=mounted();await flushPromises();await w.get('[data-testid="prediction-choice"]').setValue('pred-a');await w.findAll('button').find(b=>b.text()==='下一页候选')!.trigger('click');await flushPromises();expect(w.get('[data-testid="generate-analysis"]').attributes('disabled')).toBeUndefined();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();expect(vi.mocked(api.generateAnalysis).mock.calls[0]![0].predictionId).toBe('pred-a');w.unmount()})

it('can replay the fixed original request when current market availability is lost',async()=>{vi.mocked(api.generateAnalysis).mockRejectedValue(new Error('lost'));const {w}=mounted();await flushPromises();await w.get('[data-testid="prediction-choice"]').setValue('pred-a');await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();await w.setProps({marketVersionId:null,hasBars:false});await flushPromises();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();const calls=vi.mocked(api.generateAnalysis).mock.calls;expect(calls).toHaveLength(2);expect(calls[1]![0]).toEqual(calls[0]![0]);w.unmount()})

it('queries a previous saved range without regenerating or changing new analysis input',async()=>{const {w}=mounted();await flushPromises();await w.setProps({rangeFrom:'2026-07-09',rangeTo:'2026-10-09'});await flushPromises();await w.get('[data-testid="history-from"]').setValue('2026-07-07');await w.get('[data-testid="history-to"]').setValue('2026-10-07');await w.get('[data-testid="query-history"]').trigger('click');await flushPromises();expect(api.analyses).toHaveBeenLastCalledWith('SH600030','2026-07-07','2026-10-07',1);expect(api.generateAnalysis).not.toHaveBeenCalled();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();expect(api.generateAnalysis).toHaveBeenLastCalledWith(expect.objectContaining({from:'2026-07-09',to:'2026-10-09'}));w.unmount()})

it('recovers admitted operation with no evidence context yet without starting another request',async()=>{vi.mocked(api.analyses).mockResolvedValue({...empty(),latestAttempt:{operationId:'admitted',state:'RUNNING',analysisId:null,contextHash:null,contextReady:false,executionGeneration:1,fencingRevision:1,errorCode:null,leaseUntil:'later',instrumentId:props.instrumentId,from:props.rangeFrom,to:props.rangeTo,marketVersionId:'original-v',predictionId:'original-pred'}});const {w}=mounted();await flushPromises();expect(api.generateAnalysis).not.toHaveBeenCalled();expect(w.get('[data-testid="generate-analysis"]').text()).toContain('核对原请求');await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();expect(api.generateAnalysis).toHaveBeenCalledTimes(1);expect(api.generateAnalysis).toHaveBeenCalledWith(expect.objectContaining({operationId:'admitted',marketVersionId:'original-v',predictionId:'original-pred'}));w.unmount()})

it('restores the original analysis input after leaving and checks records without generating',async()=>{
 vi.mocked(api.generateAnalysis).mockRejectedValue(new Error('lost'))
 const first=mounted().w
 await flushPromises()
 await first.get('[data-testid="prediction-choice"]').setValue('pred-a')
 await first.get('[data-testid="generate-analysis"]').trigger('click')
 await flushPromises()
 first.unmount()
 const second=mounted().w
 try{
  await flushPromises()
  expect((second.get('[data-testid="prediction-choice"]').element as HTMLSelectElement).value).toBe('pred-a')
  expect(second.text()).toContain('原请求状态尚未确认')
  await second.get('[data-refresh]').trigger('click')
  await flushPromises()
  expect(api.analyses).toHaveBeenLastCalledWith(props.instrumentId,props.rangeFrom,props.rangeTo,1)
  expect(api.generateAnalysis).toHaveBeenCalledTimes(1)
 }finally{second.unmount()}
})

it('renders layered indicator cards, labeled readout clauses, and preserves raw precision in evidence',async()=>{
 const rich={
  ...empty(),
  items:[{
   analysisId:'rich-1',
   createdAt:'2026-12-22T07:03:00Z',
   context:{
    marketVersionId:'v',
    from:props.rangeFrom,
    to:props.rangeTo,
    providerModel:'test',
    promptVersion:'v1',
    provider:'baostock',
    priceBasis:'RAW',
    formulaVersion:'tech-v1',
    facts:{
     STOCK:'SH600006',
     AS_OF:'2026-12-21',
     CLOSE:'4.650000元（历史未复权收盘价）',
     MA5:'4.721200元',
     MA5_STATE:'收盘价低于MA5均线（仅为该日位置关系）',
     DIF:'0.01234',
     DEA:'0.00891',
     MACD:'0.00686',
     MACD_STATE:'DIF高于DEA，MACD为正（单日关系，不能据此确认交叉事件）',
     RSI14:'47.038396965338',
     RSI_STATE:'RSI14为47.038396965338，处于常用中间观察区（阈值仅辅助理解，不是交易信号）',
    },
   },
   paragraphs:[
    {kind:'overview',text:'SH600006的已保存历史行情截至2026-12-21，收盘价为4.650000元（历史未复权收盘价）。',refs:['STOCK','AS_OF','CLOSE']},
    {kind:'readout',text:'均线位置方面，收盘价低于MA5均线（仅为该日位置关系）；动能指标方面，DIF高于DEA，MACD为正（单日关系，不能据此确认交叉事件）；强弱指标方面，RSI14为47.038396965338，处于常用中间观察区（阈值仅辅助理解，不是交易信号）。',refs:['MA5_STATE','MACD_STATE','RSI_STATE']},
    {kind:'risk',text:'近期覆盖已核验，仍属于已保存日线而非实时行情；未复权历史价格可能受除权除息影响。',refs:['FRESHNESS_LIMIT','BASIS_LIMIT']},
   ],
  }],
 }
 vi.mocked(api.analyses).mockResolvedValue(rich as any)
 const p=createPinia(),auth=useAuthStore(p);auth.profile={userId:'u'} as any
 const w=mount(Panel,{props:{...props,instrumentId:'SH600006',stockName:'东风股份'},global:{plugins:[p]}})
 try{
  await flushPromises()
  expect(w.get('.stock-pill').text()).toBe('东风股份 · SH600006')
  expect(w.get('.summary-strip').text()).toContain('4.65')
  expect(w.get('.summary-strip').text()).toContain('47.04')
  expect(w.get('.summary-strip').text()).toContain('收盘价低于 MA5')
  expect(w.findAll('.clause-badge').map(b=>b.text())).toEqual(['均线位置','动能指标','强弱指标'])
  expect(w.get('.overview-lead').text()).toContain('4.65元')
  expect(w.get('.kind-overview .ref-row').text()).toContain('股票代码')
  expect(w.get('.kind-overview .ref-row').text()).toContain('行情截至')
  expect(w.findAll('.risk-list li')).toHaveLength(2)
  expect(w.get('.evidence-details').text()).toContain('47.038396965338')
 }finally{w.unmount()}
})
