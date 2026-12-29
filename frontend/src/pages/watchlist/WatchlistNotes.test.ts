import {beforeEach,expect,it,vi} from 'vitest'
import {mount,flushPromises,type VueWrapper} from '@vue/test-utils'
import {nextTick} from 'vue'
import {createRouter,createMemoryHistory} from 'vue-router'
import WatchlistNotes from './WatchlistNotes.vue'
import {watchlistNotes,addWatchlistNote,type WatchlistNote} from '../../api/watchlist'
import {searchInstruments} from '../../api/market'
import {ApiError} from '../../api/auth'
vi.mock('../../api/watchlist',async importOriginal=>{
 const actual=await importOriginal<typeof import('../../api/watchlist')>()
 return {...actual,watchlistNotes:vi.fn(),addWatchlistNote:vi.fn()}
})
vi.mock('../../api/market',async importOriginal=>{
 const actual=await importOriginal<typeof import('../../api/market')>()
 return {...actual,searchInstruments:vi.fn()}
})
beforeEach(()=>{
 vi.clearAllMocks()
 vi.mocked(watchlistNotes).mockReset().mockResolvedValue([])
 vi.mocked(addWatchlistNote).mockReset()
 vi.mocked(searchInstruments).mockReset().mockResolvedValue({items:[],page:1,size:8,total:0})
})
const note=(noteId:string,body:string,extra:Partial<WatchlistNote>={}):WatchlistNote=>({noteId,instrumentId:'SH600030',body,predictionId:null,createdAt:'2026-12-16T02:00:00Z',...extra})
async function mountNotes(props:{stocks?:string[];names?:Record<string,string>;owner?:string}={}){
 const router=createRouter({history:createMemoryHistory(),routes:[{path:'/',component:{template:'<div/>'}},{path:'/predictions',component:{template:'<div/>'}}]})
 await router.push('/');await router.isReady()
 const wrapper=mount(WatchlistNotes,{props,global:{plugins:[router]}})
 await flushPromises()
 return {wrapper,router}
}
const findButton=(w:VueWrapper,text:string)=>w.findAll('button').find(b=>b.text()===text)!
it('shows the timeline in order, appends a note with a UUID and enforces the 500-character limit',async()=>{
 vi.mocked(watchlistNotes).mockResolvedValue([note('n1','第一条笔记'),note('n2','第二条笔记')])
 vi.mocked(addWatchlistNote).mockImplementation(async input=>({noteId:input.noteId,instrumentId:input.instrumentId,body:input.body,predictionId:input.predictionId??null,createdAt:'2026-12-16T10:00:00Z'}))
 const {wrapper}=await mountNotes({owner:'owner-a',stocks:['SH600030']})
 try{
  const input=wrapper.get('input[aria-label="笔记股票代码"]')
  await input.setValue('sh600030');await flushPromises()
  expect(watchlistNotes).toHaveBeenCalledWith('SH600030')
  expect((input.element as HTMLInputElement).value).toBe('SH600030')
  const items=()=>wrapper.findAll('.timeline li').map(li=>li.text())
  expect(items()).toHaveLength(2)
  expect(items()[0]).toContain('第一条笔记')
  expect(items()[1]).toContain('第二条笔记')
  await wrapper.get('textarea').setValue(' 新笔记 ')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(addWatchlistNote).toHaveBeenCalledTimes(1)
  const call=vi.mocked(addWatchlistNote).mock.calls[0]![0]
  expect(call).toMatchObject({instrumentId:'SH600030',body:'新笔记'})
  expect(call.noteId).toMatch(/^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/i)
  expect(call.predictionId).toBeUndefined()
  expect(items()).toHaveLength(3)
  expect(items()[2]).toContain('新笔记')
  expect((wrapper.get('textarea').element as HTMLTextAreaElement).value).toBe('')
  await wrapper.get('textarea').setValue('a'.repeat(501))
  expect(wrapper.text()).toContain('最多 500 字')
  expect(wrapper.get('button[type="submit"]').attributes('disabled')).toBeDefined()
 }finally{wrapper.unmount()}
})
it('keeps the original noteId when retrying after a failed submit',async()=>{
 let attempts=0
 vi.mocked(addWatchlistNote).mockImplementation(async input=>{
  attempts++
  if(attempts===1)throw new Error('网络中断')
  return {noteId:input.noteId,instrumentId:input.instrumentId,body:input.body,predictionId:input.predictionId??null,createdAt:'2026-12-16T10:00:00Z'}
 })
 const {wrapper}=await mountNotes({owner:'owner-a',stocks:['SH600030']})
 try{
  await wrapper.get('input[aria-label="笔记股票代码"]').setValue('SH600030');await flushPromises()
  await wrapper.get('textarea').setValue('重试笔记')
  await wrapper.get('form').trigger('submit');await flushPromises()
  expect(addWatchlistNote).toHaveBeenCalledTimes(1)
  expect(wrapper.text()).toContain('保存失败：网络中断')
  const firstId=vi.mocked(addWatchlistNote).mock.calls[0]![0].noteId
  await findButton(wrapper,'重试提交').trigger('click');await flushPromises()
  expect(addWatchlistNote).toHaveBeenCalledTimes(2)
  expect(vi.mocked(addWatchlistNote).mock.calls[1]![0].noteId).toBe(firstId)
  expect(wrapper.findAll('.timeline li')).toHaveLength(1)
  expect(wrapper.text()).not.toContain('重试提交')
 }finally{wrapper.unmount()}
})
it('validates the optional prediction UUID, reports prediction errors and links saved references',async()=>{
 const predictionId='11111111-1111-4111-8111-111111111111'
 const {wrapper}=await mountNotes({owner:'owner-a',stocks:['SH600030']})
 try{
  await wrapper.get('input[aria-label="笔记股票代码"]').setValue('SH600030');await flushPromises()
  await wrapper.get('textarea').setValue('关联预测')
  await wrapper.get('#watchlist-note-prediction').setValue('bad-id')
  expect(wrapper.text()).toContain('预测编号需为 36 位 UUID 格式')
  expect(wrapper.get('button[type="submit"]').attributes('disabled')).toBeDefined()
  await wrapper.get('#watchlist-note-prediction').setValue(predictionId)
  vi.mocked(addWatchlistNote).mockRejectedValueOnce(new ApiError('NOTE_PREDICTION_INVALID','预测引用无效',422))
  await wrapper.get('form').trigger('submit');await flushPromises()
  expect(addWatchlistNote).toHaveBeenCalledWith(expect.objectContaining({instrumentId:'SH600030',body:'关联预测',predictionId}))
  expect(wrapper.text()).toContain('预测引用无效')
  expect(wrapper.findAll('.timeline li')).toHaveLength(0)
  const noteId=vi.mocked(addWatchlistNote).mock.calls[0]![0].noteId
  vi.mocked(addWatchlistNote).mockRejectedValueOnce(new ApiError('PREDICTION_SERVICE_UNAVAILABLE','服务不可用',503))
  await findButton(wrapper,'重试提交').trigger('click');await flushPromises()
  expect(wrapper.text()).toContain('预测服务暂不可用')
  vi.mocked(addWatchlistNote).mockResolvedValueOnce(note(noteId,'关联预测',{predictionId}))
  await findButton(wrapper,'重试提交').trigger('click');await flushPromises()
  expect(addWatchlistNote).toHaveBeenCalledTimes(3)
  expect(vi.mocked(addWatchlistNote).mock.calls.every(call=>call[0].noteId===noteId)).toBe(true)
  const link=wrapper.get('.timeline a')
  expect(link.text()).toContain('引用预测')
  expect(link.attributes('href')).toBe('/predictions?predictionId='+predictionId)
 }finally{wrapper.unmount()}
})
it('clears the timeline, form and ignores late responses when the account changes',async()=>{
 let resolveA!:(value:WatchlistNote[])=>void
 vi.mocked(watchlistNotes).mockReset()
  .mockImplementationOnce(()=>new Promise(resolve=>{resolveA=resolve}))
  .mockResolvedValue([note('b1','B 的笔记')])
 const {wrapper}=await mountNotes({owner:'owner-a',stocks:['SH600030']})
 try{
  await wrapper.get('input[aria-label="笔记股票代码"]').setValue('SH600030');await flushPromises()
  await wrapper.get('textarea').setValue('A 的草稿')
  await wrapper.setProps({owner:'owner-b'})
  await nextTick();await flushPromises()
  expect((wrapper.get('input[aria-label="笔记股票代码"]').element as HTMLInputElement).value).toBe('')
  resolveA([note('a1','A 的笔记')])
  await flushPromises();await nextTick()
  expect(wrapper.text()).not.toContain('A 的笔记')
  await wrapper.get('input[aria-label="笔记股票代码"]').setValue('SH600030');await flushPromises()
  expect(wrapper.text()).toContain('B 的笔记')
  expect(wrapper.text()).not.toContain('A 的笔记')
  expect(wrapper.text()).not.toContain('A 的草稿')
  expect((wrapper.get('textarea').element as HTMLTextAreaElement).value).toBe('')
 }finally{wrapper.unmount()}
})

it('shows Chinese name and stock code in the dropdown and searches remote A-share stocks by name',async()=>{
 vi.useFakeTimers()
 vi.mocked(searchInstruments).mockResolvedValueOnce({
  items:[{instrumentId:'SH600519',ticker:'600519',displayName:'贵州茅台',displayNameVerified:true,listingStatus:'ACTIVE',forecastCapability:'NOT_EVALUATED',forecastReason:'',summary:{} as never}],
  page:1,size:8,total:1
 })
 const {wrapper}=await mountNotes({owner:'owner-a',stocks:['SZ000001','SH600030'],names:{SZ000001:'平安银行',SH600030:'中信证券'}})
 try{
  const input=wrapper.get('input[aria-label="笔记股票代码"]')
  await input.trigger('focus')
  expect(wrapper.findAll('.picker-option').map(el=>el.text())).toEqual([
   expect.stringContaining('平安银行SZ000001'),
   expect.stringContaining('中信证券SH600030')
  ])
  await input.setValue('茅台')
  await vi.advanceTimersByTimeAsync(250)
  await flushPromises()
  expect(searchInstruments).toHaveBeenCalledWith('茅台',1,8)
  const opt=wrapper.get('.picker-option')
  expect(opt.text()).toContain('贵州茅台')
  expect(opt.text()).toContain('SH600519')
  await opt.trigger('mousedown')
  await flushPromises()
  expect(watchlistNotes).toHaveBeenCalledWith('SH600519')
  expect(wrapper.get('.picked-stock').text()).toContain('贵州茅台')
  expect(wrapper.get('.picked-stock').text()).toContain('SH600519')
 }finally{
  wrapper.unmount()
  vi.useRealTimers()
 }
})
