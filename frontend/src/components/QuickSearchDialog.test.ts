import {afterEach,beforeEach,describe,expect,it,vi} from 'vitest'
import {flushPromises,mount} from '@vue/test-utils'
import {createPinia,setActivePinia} from 'pinia'
import {createMemoryHistory,createRouter} from 'vue-router'
import {nextTick} from 'vue'
import QuickSearchDialog from './QuickSearchDialog.vue'
import {useAuthStore} from '../stores/auth'
import {readingHistoryKey} from '../stores/readingPreferences'
import {searchInstruments} from '../api/market'

vi.mock('../api/market',()=>({searchInstruments:vi.fn()}))

const routes=['/','/market/:id','/market/:id/predict','/alerts','/simulation','/portfolio','/backtest','/watchlist','/predictions','/messages','/comparisons'].map(path=>({path,component:{template:'<div/>'}}))

async function setup(){
 const pinia=createPinia();setActivePinia(pinia)
 const auth=useAuthStore(pinia)
 auth.profile={userId:'u1'} as never
 const router=createRouter({history:createMemoryHistory(),routes})
 await router.push('/');await router.isReady()
 const wrapper=mount(QuickSearchDialog,{props:{enabled:true},global:{plugins:[pinia,router]},attachTo:document.body})
 return {wrapper,router,auth}
}
function key(target:EventTarget,init:KeyboardEventInit){target.dispatchEvent(new KeyboardEvent('keydown',{bubbles:true,cancelable:true,...init}))}

describe('QuickSearchDialog',()=>{
 beforeEach(()=>{vi.clearAllMocks();sessionStorage.clear();localStorage.clear();document.body.innerHTML=''})
 afterEach(()=>{document.body.innerHTML='';vi.useRealTimers()})
 it('opens with Ctrl+K, focuses the input, and closes on Escape restoring previous focus',async()=>{
  const previous=document.createElement('button');document.body.appendChild(previous);previous.focus()
  const {wrapper}=await setup()
  key(window,{key:'k',ctrlKey:true});await nextTick();await flushPromises()
  expect(wrapper.find('[data-test="quick-search-dialog"]').exists()).toBe(true)
  const input=wrapper.get('input')
  expect(document.activeElement).toBe(input.element)
  await input.trigger('keydown',{key:'Escape'})
  await nextTick();await flushPromises()
  expect(wrapper.find('[data-test="quick-search-dialog"]').exists()).toBe(false)
  expect(document.activeElement).toBe(previous)
  wrapper.unmount()
 })
 it('never triggers slash shortcuts while typing, but Ctrl+K still works in a form field',async()=>{
  const {wrapper}=await setup()
  const field=document.createElement('input');document.body.appendChild(field);field.focus()
  key(field,{key:'/'});await nextTick()
  expect(wrapper.find('[data-test="quick-search-dialog"]').exists()).toBe(false)
  key(field,{key:'k',ctrlKey:true});await nextTick();await flushPromises()
  expect(wrapper.find('[data-test="quick-search-dialog"]').exists()).toBe(true)
  wrapper.unmount()
 })
 it('shows recent history and page shortcuts on empty input and jumps via keyword',async()=>{
  sessionStorage.setItem(readingHistoryKey('u1'),JSON.stringify(['/market/SH600030','/watchlist','/market/SZ000001']))
  const {wrapper,router}=await setup()
  key(window,{key:'/'});await nextTick();await flushPromises()
  const text=wrapper.get('[data-test="quick-search-dialog"]').text()
  expect(text).toContain('最近浏览 · SH600030')
  expect(text).toContain('最近浏览 · SZ000001')
  expect(text).not.toContain('最近浏览 · /watchlist')
  expect(text).toContain('模拟账户')
  await wrapper.get('input').setValue('模拟')
  const pageOption=wrapper.findAll('.quick-search-option').find(o=>o.text().includes('跳转页面 · 模拟账户'))!
  expect(pageOption).toBeTruthy()
  await pageOption.trigger('click');await flushPromises()
  expect(router.currentRoute.value.path).toBe('/simulation')
  expect(wrapper.find('[data-test="quick-search-dialog"]').exists()).toBe(false)
  wrapper.unmount()
 })
 it('debounces stock search and opens the chosen stock on Enter',async()=>{
  vi.useFakeTimers()
  vi.mocked(searchInstruments).mockResolvedValue({items:[{instrumentId:'SH600519',displayName:'贵州茅台'}]} as never)
  const {wrapper,router}=await setup()
  key(window,{key:'k',ctrlKey:true});await nextTick()
  await wrapper.get('input').setValue('600519')
  await wrapper.get('input').trigger('input')
  expect(searchInstruments).not.toHaveBeenCalled()
  await vi.advanceTimersByTimeAsync(180);await flushPromises()
  expect(searchInstruments).toHaveBeenCalledTimes(1)
  expect(searchInstruments).toHaveBeenCalledWith('600519')
  expect(wrapper.text()).toContain('贵州茅台 · SH600519')
  await wrapper.get('input').trigger('keydown',{key:'Enter'})
  await flushPromises()
  expect(router.currentRoute.value.fullPath).toBe('/market/SH600519')
  wrapper.unmount()
 })
 it('ignores stale responses when a newer query completes first',async()=>{
  vi.useFakeTimers()
  let resolveFirst:(value:unknown)=>void=()=>{}
  vi.mocked(searchInstruments).mockImplementationOnce(()=>new Promise(resolve=>{resolveFirst=resolve}) as never)
  vi.mocked(searchInstruments).mockResolvedValueOnce({items:[{instrumentId:'SH600519',displayName:'贵州茅台'}]} as never)
  const {wrapper}=await setup()
  key(window,{key:'k',ctrlKey:true});await nextTick()
  const input=wrapper.get('input')
  await input.setValue('600');await input.trigger('input')
  await vi.advanceTimersByTimeAsync(180)
  await input.setValue('600519');await input.trigger('input')
  await vi.advanceTimersByTimeAsync(180);await flushPromises()
  expect(wrapper.text()).toContain('贵州茅台')
  resolveFirst({items:[{instrumentId:'SZ000001',displayName:'平安银行'}]});await flushPromises()
  expect(wrapper.text()).toContain('贵州茅台')
  expect(wrapper.text()).not.toContain('平安银行')
  wrapper.unmount()
 })
 it('offers Shift+Enter actions and routes to simulation with the instrument preselected',async()=>{
  vi.mocked(searchInstruments).mockResolvedValue({items:[{instrumentId:'SH600519',displayName:'贵州茅台'}]} as never)
  const {wrapper,router}=await setup()
  key(window,{key:'k',ctrlKey:true});await nextTick()
  const input=wrapper.get('input')
  await input.setValue('贵州茅台');await input.trigger('input')
  await new Promise(resolve=>setTimeout(resolve,200));await flushPromises()
  await input.trigger('keydown',{key:'Enter',shiftKey:true})
  expect(wrapper.find('.quick-search-actions').exists()).toBe(true)
  const order=wrapper.findAll('.action-grid button').find(b=>b.text()==='模拟下单')!
  await order.trigger('click');await flushPromises()
  expect(router.currentRoute.value.fullPath).toBe('/simulation?instrumentId=SH600519')
  wrapper.unmount()
 })
 it('clears the previous account reading history and closes when the account changes',async()=>{
  sessionStorage.setItem(readingHistoryKey('u1'),JSON.stringify(['/market/SH600030']))
  const {wrapper,auth}=await setup()
  key(window,{key:'k',ctrlKey:true});await nextTick()
  expect(wrapper.find('[data-test="quick-search-dialog"]').exists()).toBe(true)
  auth.profile={userId:'u2'} as never
  await nextTick();await flushPromises()
  expect(sessionStorage.getItem(readingHistoryKey('u1'))).toBeNull()
  expect(wrapper.find('[data-test="quick-search-dialog"]').exists()).toBe(false)
  wrapper.unmount()
 })
})