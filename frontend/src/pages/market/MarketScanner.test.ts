import {mount,flushPromises} from '@vue/test-utils'
import {it,vi,expect,beforeEach} from 'vitest'
import MarketScanner from './MarketScanner.vue'
import {request} from '../../api/auth'
import {screeningPlans,saveScreeningPlan,copyScreeningPlan,deleteScreeningPlan,saveScreeningRun,screeningRuns,compareScreeningRuns} from '../../api/screening'
vi.mock('../../api/auth',()=>({request:vi.fn()}))
vi.mock('../../stores/auth',()=>({useAuthStore:()=>({profile:{userId:'test'}})}))
vi.mock('../../api/screening',()=>({
 screeningPlans:vi.fn(),saveScreeningPlan:vi.fn(),copyScreeningPlan:vi.fn(),deleteScreeningPlan:vi.fn(),
 saveScreeningRun:vi.fn(),screeningRuns:vi.fn(),screeningRun:vi.fn(),compareScreeningRuns:vi.fn()
}))
const plan=(over:Record<string,unknown>={})=>({planId:'p1',name:'趋势观察',rules:['ma','high'],modelOnly:false,createdAt:'2026-12-16T00:00:00Z',updatedAt:'2026-12-16T00:00:00Z',...over})
const run=(id:string,tradeDate:string,hits=1)=>({runId:id,planId:null,planName:'',rules:['ma'],modelOnly:false,tradeDate,scanned:10,participated:8,missing:2,failed:0,hitCount:hits,createdAt:'2026-12-16T00:00:00Z'})
const scanResult=(over:Record<string,unknown>={})=>({state:'DONE',scanned:2,skipped:0,failed:0,finished:'2026-12-16T00:00:00Z',tradeDate:'2026-12-16',participated:1,missing:1,
 missingReasons:{noData:0,staleDate:0,suspended:1,invalid:0},
 items:[{instrumentId:'SH600030',name:'样本',date:'2026-12-16',rules:['ma','high'],score:{score:60,version:'feature-score-v1',factors:{trend:true,momentum:false,volume:false,rsi:true,breakout:false}}}],
 scoreSpec:{version:'feature-score-v1',totalWeight:100,factors:[],note:'评分仅按公开规则加权，不是上涨概率。'},...over})
beforeEach(()=>{
 localStorage.clear()
 vi.mocked(request).mockReset()
 vi.mocked(screeningPlans).mockReset().mockResolvedValue([])
 vi.mocked(saveScreeningPlan).mockReset()
 vi.mocked(copyScreeningPlan).mockReset()
 vi.mocked(deleteScreeningPlan).mockReset()
 vi.mocked(saveScreeningRun).mockReset().mockResolvedValue({run:run('r', '2026-12-16'),hits:[]})
 vi.mocked(screeningRuns).mockReset().mockResolvedValue([])
 vi.mocked(compareScreeningRuns).mockReset()
})
const mountScanner=()=>mount(MarketScanner,{props:{saved:[],busy:false,predictable:()=>true,ready:true},global:{stubs:{RouterLink:{template:'<a><slot/></a>'}}}})
const findButton=(view:ReturnType<typeof mountScanner>,text:string)=>view.findAll('button').find(button=>button.text()===text)!

it('applies combined rules before pagination and never scans at page load',async()=>{
 const items=Array.from({length:25},(_,i)=>({instrumentId:'SH'+i,name:'stock'+i,date:'2026-12-11',rules:i===24?['ma','high']:['ma']}))
 vi.mocked(request).mockResolvedValue({state:'DONE',scanned:25,skipped:0,failed:0,participated:25,missing:0,items,finished:'2026-12-12T00:00:00Z'})
 const view=mountScanner()
 await flushPromises()
 expect(request).not.toHaveBeenCalled()
 await findButton(view,'查看全市场结果').trigger('click')
 await flushPromises()
 expect(view.text()).not.toContain('stock24')
 await view.get('input[value="high"]').setValue(true)
 expect(view.text()).toContain('stock24')
 expect(view.text()).not.toContain('stock0')
 expect(request).toHaveBeenCalledTimes(1)
 expect(view.text()).toContain('行情日期')
})

it('records each completed scan automatically and retries with the same runId after a network failure',async()=>{
 vi.mocked(request).mockResolvedValue(scanResult())
 vi.mocked(saveScreeningRun).mockRejectedValueOnce(new Error('网络中断')).mockResolvedValue({run:run('r','2026-12-16'),hits:[]})
 const view=mountScanner()
 await flushPromises()
 await findButton(view,'查看全市场结果').trigger('click')
 await flushPromises()
 expect(saveScreeningRun).toHaveBeenCalledTimes(1)
 const first=vi.mocked(saveScreeningRun).mock.calls[0]![0]
 expect(first).toMatchObject({rules:['ma'],modelOnly:false,tradeDate:'2026-12-16',scanned:2,participated:1,missing:1,failed:0,
  hits:[{id:'SH600030',name:'样本',rules:['ma','high']}]})
 expect(first.runId).toMatch(/^[0-9a-f-]{36}$/)
 expect(view.text()).toContain('执行记录暂未保存')
 await findButton(view,'重试保存记录').trigger('click')
 await flushPromises()
 expect(saveScreeningRun).toHaveBeenCalledTimes(2)
 expect(vi.mocked(saveScreeningRun).mock.calls[1]![0]).toEqual(first)
 expect(view.text()).toContain('本次执行已保存到执行历史')
 expect(view.text()).not.toContain('重试保存记录')
 expect(view.text()).toContain('不是上涨概率')
})

it('discloses industry comparison coverage and marks a partial full-market snapshot',async()=>{
 const industry={date:'2026-12-16',previous:'2026-12-15',standard:'证监会行业分类',excluded:0,
  groups:[{name:'C27医药制造业',count:1500,up:800,previousUp:700},{name:'J67资本市场服务',count:1245,up:700,previousUp:680}]}
 vi.mocked(request).mockResolvedValue(scanResult({scanned:5224,participated:2747,missing:2477,industry}))
 const view=mountScanner()
 await flushPromises()
 await findButton(view,'查看全市场结果').trigger('click')
 await flushPromises()
 const coverage=view.get('[data-test="industry-coverage"]')
 expect(coverage.text()).toContain('2745 / 全目录 5224')
 expect(coverage.text()).toContain('52.5%')
 expect(coverage.text()).toContain('当前为部分快照')
 expect(view.text()).toContain('仅覆盖有同期分类与行情的可比样本')
})

it('loads account plans, shows score factors, saves, copies and deletes with inline confirmation',async()=>{
 vi.mocked(screeningPlans).mockResolvedValueOnce([]).mockResolvedValueOnce([plan()]).mockResolvedValueOnce([plan({planId:'p2',name:'新方案 副本'})]).mockResolvedValueOnce([])
 vi.mocked(saveScreeningPlan).mockResolvedValue(plan({name:'新方案'}))
 vi.mocked(copyScreeningPlan).mockResolvedValue(plan({planId:'p2',name:'新方案 副本'}))
 vi.mocked(deleteScreeningPlan).mockResolvedValue(null)
 const view=mountScanner()
 await flushPromises()
 const nameInput=view.get('input[aria-label="方案名称"]')
 await nameInput.setValue('新方案')
 await findButton(view,'保存为新方案').trigger('click')
 await flushPromises()
 expect(saveScreeningPlan).toHaveBeenCalledWith({planId:null,name:'新方案',rules:['ma'],modelOnly:false})
 await findButton(view,'复制为副本').trigger('click')
 await flushPromises()
 expect(copyScreeningPlan).toHaveBeenCalledWith('p1','新方案 副本')
 expect((view.get('input[aria-label="方案名称"]').element as HTMLInputElement).value).toBe('新方案 副本')
 await findButton(view,'删除方案').trigger('click')
 expect(view.text()).toContain('不影响已有执行历史')
 expect(deleteScreeningPlan).not.toHaveBeenCalled()
 await findButton(view,'确认删除').trigger('click')
 await flushPromises()
 expect(deleteScreeningPlan).toHaveBeenCalledWith('p2')
 expect(view.text()).toContain('已删除方案')
})

it('loads a saved plan on mount and displays score, dates, counts and missing reasons',async()=>{
 vi.mocked(screeningPlans).mockResolvedValue([plan()])
 vi.mocked(request).mockResolvedValue(scanResult())
 const view=mountScanner()
 await flushPromises()
 expect(screeningPlans).toHaveBeenCalledTimes(1)
 expect(view.text()).toContain('已载入账号方案：趋势观察')
 expect((view.get('input[value="ma"]').element as HTMLInputElement).checked).toBe(true)
 expect((view.get('input[value="high"]').element as HTMLInputElement).checked).toBe(true)
 await findButton(view,'查看全市场结果').trigger('click')
 await flushPromises()
 expect(view.text()).toContain('行情日期 2026-12-16')
 expect(view.text()).toContain('参与 1 只')
 expect(view.text()).toContain('缺失 1 只')
 expect(view.text()).toContain('停牌 1')
 expect(view.text()).toContain('60 分')
 expect(view.text()).toContain('评分仅按公开规则加权，不是上涨概率')
})

it('lists run history and compares two selected runs',async()=>{
 vi.mocked(screeningRuns).mockResolvedValue([run('a','2026-12-15'),run('b','2026-12-16',2)])
 vi.mocked(compareScreeningRuns).mockResolvedValue({
  from:run('a','2026-12-15'),to:run('b','2026-12-16',2),conditionChanged:true,dateChanged:true,
  hitDiff:{added:['SH600004'],removed:['SH600001'],kept:['SH600030'],addedCount:1,removedCount:1,keptCount:1},
  missingDiff:{fromMissing:2,toMissing:1,delta:-1,fromParticipated:8,toParticipated:9}
 })
 const view=mountScanner()
 await flushPromises()
 await findButton(view,'查看执行历史').trigger('click')
 await flushPromises()
 expect(screeningRuns).toHaveBeenCalledWith(undefined,20)
 expect(view.text()).toContain('2026-12-15')
 const checkboxes=view.findAll('.run-row input[type="checkbox"]')
 expect(checkboxes).toHaveLength(2)
 await checkboxes[0]!.setValue(true)
 await checkboxes[1]!.setValue(true)
 await findButton(view,'比较所选两次执行').trigger('click')
 await flushPromises()
 expect(compareScreeningRuns).toHaveBeenCalledWith('a','b')
 const text=view.text()
 expect(text).toContain('条件变化：是')
 expect(text).toContain('行情日期变化：是')
 expect(text).toContain('缺失变化：2 → 1（-1）')
 expect(text).toContain('新增命中 1 只')
 expect(text).toContain('SH600004')
 expect(text).toContain('移除命中 1 只')
 expect(text).toContain('SH600001')
})
