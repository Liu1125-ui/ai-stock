import {mount} from '@vue/test-utils'
import {nextTick} from 'vue'
import {expect,it,beforeEach} from 'vitest'
import {createPinia,setActivePinia} from 'pinia'
import AiAssistantPage from './AiAssistantPage.vue'
import {useAuthStore} from '../../stores/auth'
import {clearAiContexts,currentAiContext,setAiContext} from '../../stores/aiContext'

const RouterLink={props:['to'],template:'<a :data-to="to"><slot/></a>'}
let auth:ReturnType<typeof useAuthStore>
beforeEach(()=>{setActivePinia(createPinia());clearAiContexts();sessionStorage.clear();auth=useAuthStore();auth.profile={userId:'user-a'} as never})

it('lists the saved contexts where evidence-bound AI questions can be used',()=>{
 const wrapper=mount(AiAssistantPage,{global:{stubs:{RouterLink}}})
 try{
  const text=wrapper.text()
  expect(text).toContain('AI 问答')
  expect(text).toContain('单股行情与分析')
  expect(text).toContain('预测记录')
  expect(text).toContain('股票对比')
  expect(text).toContain('持仓估值')
  expect(text).toContain('不能修改持仓、预测')
  expect(text).toContain('不会自动发起')
  expect(text).toContain('当前记录上下文')
 }finally{wrapper.unmount()}
})

it('shows the current record context, links back to its source and clears on request',async()=>{
 setAiContext('user-a',{kind:'PREDICTION',label:'预测记录 · SH600030',route:'/market/SH600030/predict',recordId:'9c81be78-9bda-400d-a85c-a888cb6dca63',updatedAt:'2026-12-16T00:00:00.000Z'})
 const wrapper=mount(AiAssistantPage,{global:{stubs:{RouterLink}}})
 try{
  const current=wrapper.get('[data-test="ai-current-context"]').text()
  expect(current).toContain('预测记录 · SH600030')
  expect(current).toContain('9c81be78…')
  expect(current).not.toContain('9c81be78-9bda-400d-a85c-a888cb6dca63')
  expect(wrapper.get('[data-test="ai-return-record"]').attributes('data-to')).toBe('/market/SH600030/predict')
  await wrapper.get('[data-test="ai-clear-context"]').trigger('click')
  expect(currentAiContext('user-a')).toBeNull()
  expect(wrapper.get('[data-test="ai-current-context"]').text()).toContain('还没有当前记录')
 }finally{wrapper.unmount()}
})

it('clears context when the account changes',async()=>{
 setAiContext('user-a',{kind:'COMPARISON',label:'股票对比 · abcdef12',route:'/comparisons',recordId:'c-1',updatedAt:'2026-12-16T00:00:00.000Z'})
 auth.profile={userId:'user-b'} as never
 await nextTick()
 expect(currentAiContext('user-a')).toBeNull();expect(currentAiContext('user-b')).toBeNull()
})
