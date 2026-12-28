import {beforeEach,expect,it,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import {createPinia,setActivePinia} from 'pinia'
import ElementPlus from 'element-plus'
import {createMemoryHistory,createRouter} from 'vue-router'
import {useAuthStore} from '../../stores/auth'
import {ApiError} from '../../api/auth'
import * as api from '../../api/positions'
import * as ledgerApi from '../../api/portfolioLedger'
import {summaries,searchInstruments} from '../../api/market'
import PortfolioPage from './PortfolioPage.vue'
vi.mock('../../api/positions',()=>({listPositions:vi.fn(),createPosition:vi.fn(),updatePosition:vi.fn(),deletePosition:vi.fn(),positionOperation:vi.fn(),preflightPositionImport:vi.fn(),applyPositionImport:vi.fn(),positionImportOperation:vi.fn()}))
vi.mock('../../api/portfolioLedger',()=>({portfolioLedger:vi.fn(),portfolioTransactions:vi.fn(),openPortfolioLedger:vi.fn(),appendPortfolioTransaction:vi.fn(),portfolioValuations:vi.fn(),savePortfolioValuation:vi.fn(),portfolioAnalytics:vi.fn()}))
vi.mock('../../api/market',()=>({summaries:vi.fn(),searchInstruments:vi.fn()}))
vi.mock('../../api/predictions',async original=>({...await original<typeof import('../../api/predictions')>(),publishedModels:vi.fn(async()=>({items:[],headRevision:0}))}))
const row={positionId:'33333333-3333-3333-3333-333333333333',instrumentId:'SH600030',quantity:'1',averageCost:'123.456789',revision:'1',createdAt:'2026-10-18T00:00:00Z',updatedAt:'2026-10-18T00:00:00Z'}
const receipt={requestId:'req',action:'CREATE',state:'CREATED',httpStatus:201,code:'OK',message:'操作已保存',positionId:row.positionId,bookRevision:'1',position:row}
const mountPage=()=>mount(PortfolioPage,{global:{plugins:[ElementPlus],stubs:{PortfolioAnalysisPanel:true,RouterLink:{props:['to'],template:'<a :href="to"><slot/></a>'}}}})
beforeEach(()=>{vi.resetAllMocks();setActivePinia(createPinia());useAuthStore().profile={userId:'owner',role:'USER'} as never;vi.mocked(ledgerApi.portfolioLedger).mockResolvedValue({active:false,startDate:null,revision:0,cashFen:0,openingPositions:[],positions:[],transactionCount:0,openedAt:null});vi.mocked(ledgerApi.portfolioTransactions).mockResolvedValue({items:[]});vi.mocked(api.listPositions).mockResolvedValue({bookRevision:'0',items:[]});vi.mocked(searchInstruments).mockResolvedValue({items:[{instrumentId:'SH600030',displayName:'中信证券',displayNameVerified:true}],total:1,page:1,size:20} as never)})
async function fill(w:ReturnType<typeof mountPage>){await w.get('[data-test="position-stock"]').setValue('SH600030');await w.get('[data-test="position-quantity"]').setValue('1');await w.get('[data-test="position-cost"]').setValue('123.456789')}
it('loads empty holdings without writing or inventing valuation',async()=>{const w=mountPage();await flushPromises();try{expect(w.text()).toContain('还没有持仓记录');expect(w.findComponent({name:'PortfolioAnalysisPanel'}).exists()).toBe(true);expect(api.createPosition).not.toHaveBeenCalled();expect(api.updatePosition).not.toHaveBeenCalled();expect(api.deletePosition).not.toHaveBeenCalled()}finally{w.unmount()}})
it('creates exact input and reloads persisted holdings',async()=>{vi.mocked(api.createPosition).mockResolvedValue(receipt);const w=mountPage();await flushPromises();try{await fill(w);vi.mocked(api.listPositions).mockResolvedValue({bookRevision:'1',items:[row]});await w.get('[data-test="position-save"]').trigger('submit');await flushPromises();expect(api.createPosition).toHaveBeenCalledWith(expect.objectContaining({quantity:'1',averageCost:'123.456789',instrumentId:'SH600030'}));expect(w.text()).toContain('123.456789')}finally{w.unmount()}})
it('requires confirmation and sends current revision on removal',async()=>{vi.mocked(api.listPositions).mockResolvedValue({bookRevision:'1',items:[row]});vi.mocked(api.deletePosition).mockResolvedValue({...receipt,action:'DELETE',state:'DELETED',position:null,bookRevision:'2'});const w=mountPage();await flushPromises();try{await w.get('[data-test="position-remove"]').trigger('click');expect(api.deletePosition).not.toHaveBeenCalled();vi.mocked(api.listPositions).mockResolvedValue({bookRevision:'2',items:[]});await w.get('[data-test="position-confirm-remove"]').trigger('click');await flushPromises();expect(api.deletePosition).toHaveBeenCalledWith(row.positionId,expect.objectContaining({expectedRevision:'1'}));expect(w.text()).toContain('还没有持仓记录')}finally{w.unmount()}})
it('preserves edit input after conflict and requires explicit reload',async()=>{vi.mocked(api.listPositions).mockResolvedValue({bookRevision:'1',items:[row]});vi.mocked(api.updatePosition).mockRejectedValue(new ApiError('POSITION_REVISION_CONFLICT','持仓已被修改',409));const w=mountPage();await flushPromises();try{await w.get('[data-test="position-edit"]').trigger('click');await w.get('[data-test="position-quantity"]').setValue('2');await w.get('[data-test="position-save"]').trigger('submit');await flushPromises();expect(w.text()).toContain('持仓已被修改');expect((w.get('[data-test="position-quantity"]').element as HTMLInputElement).value).toBe('2');expect(w.get('[data-test="position-save"]').attributes('disabled')).toBeDefined()}finally{w.unmount()}})
it('queries uncertain operation and retries only the original payload',async()=>{vi.mocked(api.createPosition).mockRejectedValueOnce(new ApiError('NETWORK_UNAVAILABLE','连接失败',0)).mockResolvedValueOnce(receipt);vi.mocked(api.positionOperation).mockRejectedValueOnce(new ApiError('RESOURCE_NOT_FOUND','尚无回执',404));const w=mountPage();await flushPromises();try{await fill(w);await w.get('[data-test="position-save"]').trigger('submit');await flushPromises();const original=vi.mocked(api.createPosition).mock.calls[0][0];await w.get('[data-test="position-recover"]').trigger('click');await flushPromises();expect(api.positionOperation).toHaveBeenCalledWith(original.requestId);await w.get('[data-test="position-retry"]').trigger('click');await flushPromises();expect(api.createPosition).toHaveBeenNthCalledWith(2,original)}finally{w.unmount()}})
it('keeps current records when stock search is unavailable',async()=>{vi.mocked(api.listPositions).mockResolvedValue({bookRevision:'1',items:[row]});vi.mocked(searchInstruments).mockRejectedValue(new Error('行情身份服务不可用'));const w=mountPage();await flushPromises();try{expect(w.text()).toContain('SH600030');expect(w.get('[data-test="position-edit"]').attributes('disabled')).toBeUndefined();expect(w.get('[data-test="position-remove"]').attributes('disabled')).toBeUndefined()}finally{w.unmount()}})
it('ignores old account response after account changes',async()=>{let resolve!:(v:api.PositionBook)=>void;vi.mocked(api.listPositions).mockReturnValueOnce(new Promise(done=>{resolve=done})).mockResolvedValueOnce({bookRevision:'0',items:[]});const w=mountPage();await flushPromises();try{useAuthStore().profile={userId:'other',role:'ADMIN'} as never;await flushPromises();resolve({bookRevision:'1',items:[row]});await flushPromises();expect(w.text()).not.toContain('123.456789');expect(w.text()).toContain('还没有持仓记录')}finally{w.unmount()}})

it('restores an accepted operation from its receipt without submitting twice',async()=>{
 vi.mocked(api.createPosition).mockRejectedValue(new ApiError('NETWORK_UNAVAILABLE','连接失败',0));vi.mocked(api.positionOperation).mockResolvedValue(receipt)
 const w=mountPage();await flushPromises();try{await fill(w);await w.get('[data-test="position-save"]').trigger('submit');await flushPromises();await w.get('[data-test="position-recover"]').trigger('click');await flushPromises();expect(api.createPosition).toHaveBeenCalledTimes(1);expect(w.find('[data-test="position-retry"]').exists()).toBe(false);expect(w.text()).toContain('持仓操作已保存')}finally{w.unmount()}
})
it('does not apply an old mutation response to a new account',async()=>{
 let resolve!:(v:api.PositionReceipt)=>void;vi.mocked(api.createPosition).mockReturnValue(new Promise(done=>{resolve=done}))
 const w=mountPage();await flushPromises();try{await fill(w);await w.get('[data-test="position-save"]').trigger('submit');await flushPromises();useAuthStore().profile={userId:'another',role:'USER'} as never;await flushPromises();resolve(receipt);await flushPromises();expect(w.text()).not.toContain('持仓操作已保存');expect(w.find('[data-test="position-recover"]').exists()).toBe(false);expect((w.get('[data-test="position-cost"]').element as HTMLInputElement).value).toBe('')}finally{w.unmount()}
})

it('passes only a successfully read book revision to saved valuation',async()=>{const w=mountPage();await flushPromises();expect(w.findComponent({name:'PortfolioAnalysisPanel'}).props('currentBookRevision')).toBe('0');vi.mocked(api.listPositions).mockRejectedValueOnce(new Error('持仓服务暂不可用'));await w.get('header button').trigger('click');await flushPromises();expect(w.findComponent({name:'PortfolioAnalysisPanel'}).props('currentBookRevision')).toBe(null);w.unmount()})

it('previews the saved and draft holding values before a modification',async()=>{
 vi.mocked(api.listPositions).mockResolvedValue({bookRevision:'1',items:[row]})
 const w=mountPage()
 try{
  await flushPromises()
  await w.get('[data-test="position-edit"]').trigger('click')
  await w.get('[data-test="position-quantity"]').setValue('8')
  const preview=w.get('[aria-label="待保存的持仓修改"]')
  expect(preview.text()).toContain('原股数 1')
  expect(preview.text()).toContain('新股数 8')
  expect(api.updatePosition).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

it('keeps a dirty draft when route navigation is cancelled and releases the leave guard afterwards',async()=>{
 const router=createRouter({history:createMemoryHistory(),routes:[
  {path:'/portfolio',component:PortfolioPage},{path:'/',component:{template:'<p>首页</p>'}},
 ]})
 await router.push('/portfolio')
 const w=mount({template:'<router-view/>'},{global:{plugins:[router,ElementPlus],stubs:{PortfolioAnalysisPanel:true}}})
 const confirm=vi.spyOn(window,'confirm').mockReturnValue(false)
 try{
  await flushPromises()
  await w.get('[data-test="position-cost"]').setValue('12')
  const beforeUnload=new Event('beforeunload',{cancelable:true})
  window.dispatchEvent(beforeUnload)
  expect(beforeUnload.defaultPrevented).toBe(true)
  await router.push('/')
  expect(router.currentRoute.value.path).toBe('/portfolio')
  expect((w.get('[data-test="position-cost"]').element as HTMLInputElement).value).toBe('12')
  confirm.mockReturnValue(true)
  await router.push('/')
  await flushPromises()
  expect(router.currentRoute.value.path).toBe('/')
  const afterUnload=new Event('beforeunload',{cancelable:true})
  window.dispatchEvent(afterUnload)
  expect(afterUnload.defaultPrevented).toBe(false)
 }finally{confirm.mockRestore();w.unmount()}
})

it('labels Tencent as quote-only and keeps it out of the selectable holdings',async()=>{
 vi.mocked(searchInstruments).mockResolvedValue({items:[
  {instrumentId:'HK00700',displayName:'腾讯控股',displayNameVerified:true},
  {instrumentId:'SH600030',displayName:'中信证券',displayNameVerified:true}
 ],total:2,page:1,size:20} as never)
 const w=mountPage()
 try{
  await flushPromises()
  const tencent=w.get('option[value="HK00700"]')
  expect(tencent.attributes('disabled')).toBeDefined()
  expect(tencent.text()).toContain('暂不支持持仓')
  expect(w.get('option[value="SH600030"]').attributes('disabled')).toBeUndefined()
 }finally{w.unmount()}
})

it('uses the Chinese name above the position code even outside search results',async()=>{
 vi.mocked(api.listPositions).mockResolvedValue({bookRevision:'1',items:[row]})
 vi.mocked(searchInstruments).mockResolvedValue({items:[]} as never)
 vi.mocked(summaries).mockResolvedValue([{instrumentId:row.instrumentId,displayName:'中信证券',displayNameVerified:true}] as never)
 const w=mountPage()
 await flushPromises()
 expect(w.get('.position-row strong').text()).toBe('中信证券')
 expect(w.get('.position-row strong + .hint').text()).toBe(row.instrumentId)
 w.unmount()
})

it('locks manual maintenance while a CSV preview is active and reloads after import',async()=>{
 const updated={...row,quantity:'2',revision:'2',averageCost:'25.860000'}
 vi.mocked(api.listPositions).mockResolvedValueOnce({bookRevision:'1',items:[row]}).mockResolvedValueOnce({bookRevision:'2',items:[updated]})
 const preview:api.PositionImportPreview={bookRevision:'1',valid:true,errors:[],rows:[{line:2,instrumentId:'SH600030',displayName:'中信证券',quantity:'2',averageCost:'25.860000',action:'UPDATE',currentQuantity:'1',currentAverageCost:'123.456789',errors:[]}],retained:[],createCount:0,updateCount:1,unchangedCount:0,retainedCount:0}
 const receipt:api.PositionImportReceipt={requestId:'import-request',state:'IMPORTED',message:'持仓导入已保存',expectedBookRevision:'1',previousBookRevision:'1',bookRevision:'2',createdCount:0,updatedCount:1,unchangedCount:0,retainedCount:0,createdAt:'2026-12-16T00:00:00Z'}
 vi.mocked(api.preflightPositionImport).mockResolvedValue(preview)
 vi.mocked(api.applyPositionImport).mockResolvedValue(receipt)
 const w=mountPage()
 try{
  await flushPromises()
  const input=w.get('[data-test="import-file"]'),element=input.element as HTMLInputElement
  Object.defineProperty(element,'files',{value:[new File(['instrumentId,quantity,averageCost\nSH600030,2,25.86\n'],'positions.csv',{type:'text/csv'})],configurable:true})
  await input.trigger('change')
  await vi.waitFor(()=>expect(w.get('[data-test="import-file-info"]').text()).toContain('positions.csv'))
  await flushPromises()
  await w.get('[data-test="import-preflight"]').trigger('click')
  await flushPromises()
  expect(w.get('[data-test="position-edit"]').attributes('disabled')).toBeDefined()
  expect(w.get('[data-test="position-remove"]').attributes('disabled')).toBeDefined()
  expect(w.get('header button').attributes('disabled')).toBeDefined()
  await w.get('[data-test="import-ack"]').setValue(true)
  await w.get('[data-test="import-apply"]').trigger('click')
  await flushPromises()
  expect(api.applyPositionImport).toHaveBeenCalledWith(expect.objectContaining({expectedBookRevision:'1',csv:'instrumentId,quantity,averageCost\nSH600030,2,25.86\n'}))
  expect(w.text()).toContain('持仓导入已保存')
  expect(w.get('[data-test="position-edit"]').attributes('disabled')).toBeUndefined()
  expect(w.get('header button').attributes('disabled')).toBeUndefined()
  expect(w.text()).toContain('2 股')
 }finally{w.unmount()}
})


it('locks manual holdings and CSV import when the portfolio ledger is active',async()=>{
 vi.mocked(api.listPositions).mockResolvedValue({bookRevision:'L2',items:[row]})
 vi.mocked(ledgerApi.portfolioLedger).mockResolvedValue({active:true,startDate:'2026-09-01',revision:2,cashFen:435200,openingPositions:[{instrumentId:'SH600030',quantity:1,averageCost:'123.456789'}],positions:[{instrumentId:'SH600030',quantity:1,averageCost:'123.456789'}],transactionCount:2,openedAt:'2026-09-01T00:00:00Z'})
 vi.mocked(ledgerApi.portfolioTransactions).mockResolvedValue({items:[]})
 const w=mountPage()
 try{
  await flushPromises()
  expect(w.get('[data-test="ledger-lock"]').text()).toContain('当前持仓由组合账本推导，手工持仓已作为期初锁定')
  expect(w.get('[data-test="position-edit"]').attributes('disabled')).toBeDefined()
  expect(w.get('[data-test="position-remove"]').attributes('disabled')).toBeDefined()
  expect(w.get('[data-test="import-file"]').attributes('disabled')).toBeDefined()
  expect(w.text()).toContain('组合账本已启用，手工持仓已作为期初锁定，不再通过 CSV 导入修改')
  expect(w.text()).toContain('持仓版本 L2')
 }finally{w.unmount()}
})
