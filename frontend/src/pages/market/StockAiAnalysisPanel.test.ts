import {mount,flushPromises} from '@vue/test-utils'
import {beforeEach,it,expect,vi} from 'vitest'
import {createPinia} from 'pinia'
import {useAuthStore} from '../../stores/auth'
import Panel from './StockAiAnalysisPanel.vue'
import * as api from '../../api/analyses'
vi.mock('../../api/analyses',()=>({analyses:vi.fn(),generateAnalysis:vi.fn()}))
const props={instrumentId:'SH600030',rangeFrom:'2026-07-07',rangeTo:'2026-10-07',marketVersionId:'v',hasBars:true}
const empty=()=>({configured:true,items:[],latestAttempt:null,total:0,page:1})
const saved=()=>({...empty(),items:[{analysisId:'a',createdAt:'now',context:{marketVersionId:'v',from:props.rangeFrom,to:props.rangeTo,facts:{AS_OF:'2026-09-30',STOCK:'SH600030'},providerModel:'test',promptVersion:'v1',provider:'baostock',priceBasis:'RAW',formulaVersion:'tech-v1'},paragraphs:[{kind:'overview',text:'行情截止于2026-09-30。',refs:['AS_OF']}]}]})
function mounted(){const p=createPinia(),auth=useAuthStore(p);auth.profile={userId:'u'} as any;return {auth,w:mount(Panel,{props,global:{plugins:[p]}})}}
beforeEach(()=>{vi.resetAllMocks();vi.mocked(api.analyses).mockResolvedValue(empty());vi.mocked(api.generateAnalysis).mockResolvedValue({operationId:'op',state:'FAILED',analysisId:null,contextHash:'h',errorCode:'AI_SERVICE_FROZEN',leaseUntil:'later'})})
it('queries on entry and refresh but only generates on explicit click',async()=>{const {w}=mounted();await flushPromises();expect(api.generateAnalysis).not.toHaveBeenCalled();await w.get('[data-refresh]').trigger('click');await flushPromises();expect(api.generateAnalysis).not.toHaveBeenCalled();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();expect(api.generateAnalysis).toHaveBeenCalledTimes(1);expect(w.text()).toContain('服务已暂停');w.unmount()})
it('keeps saved analysis if refreshing fails',async()=>{vi.mocked(api.analyses).mockResolvedValueOnce(saved() as any).mockRejectedValueOnce(new Error('offline'));const {w}=mounted();await flushPromises();await w.get('[data-refresh]').trigger('click');await flushPromises();expect(w.text()).toContain('2026-09-30');expect(w.text()).toContain('查询失败');w.unmount()})
it('ignores late old stock and logged out responses',async()=>{let resolve!:(v:any)=>void;vi.mocked(api.analyses).mockReturnValueOnce(new Promise(r=>resolve=r));const {w,auth}=mounted();await w.setProps({instrumentId:'SH600000'});auth.profile=null;resolve(saved());await flushPromises();expect(w.text()).not.toContain('行情截止于2026-09-30');w.unmount()})
it('does not use a new operation after unknown network outcome',async()=>{vi.mocked(api.generateAnalysis).mockRejectedValue(new Error('lost'));const {w}=mounted();await flushPromises();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();await w.get('[data-testid="generate-analysis"]').trigger('click');await flushPromises();const calls=vi.mocked(api.generateAnalysis).mock.calls;expect(calls).toHaveLength(2);expect(calls[1]![0].operationId).toBe(calls[0]![0].operationId);w.unmount()})
it('uses pure text and flags old version',async()=>{const s=saved();s.items[0]!.context.marketVersionId='old';s.items[0]!.paragraphs[0]!.text='<img src=x onerror=alert(1)>';vi.mocked(api.analyses).mockResolvedValue(s as any);const {w}=mounted();await flushPromises();expect(w.find('img').exists()).toBe(false);expect(w.text()).toContain('旧行情版本');w.unmount()})
