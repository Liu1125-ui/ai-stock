import {mount} from '@vue/test-utils'
import {beforeEach,expect,it,vi} from 'vitest'
import NewUserGuide from './NewUserGuide.vue'

const key=(userId:string)=>`aistock:new-user-guide:v1:${userId}`

beforeEach(()=>localStorage.clear())

it('explains the three starting steps and the model boundary',()=>{
 const wrapper=mount(NewUserGuide,{props:{userId:'member'}})
 try{
  expect(wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(true)
  expect(wrapper.findAll('.guide-steps li')).toHaveLength(3)
  expect(wrapper.text()).toContain('搜索证券')
  expect(wrapper.text()).toContain('发起预测')
  expect(wrapper.text()).toContain('并非在每个样本都优于价格不变基线')
  expect(wrapper.get('a[href="#stock-query"]').text()).toBe('去搜索股票')
 }finally{wrapper.unmount()}
})

it('remembers dismissal for one account without hiding the guide for another',async()=>{
 const first=mount(NewUserGuide,{props:{userId:'one'}})
 try{
  await first.get('[data-testid="new-user-guide-dismiss"]').trigger('click')
  expect(first.find('[data-testid="new-user-guide"]').exists()).toBe(false)
  expect(localStorage.getItem(key('one'))).toBe('1')
 }finally{first.unmount()}
 const again=mount(NewUserGuide,{props:{userId:'one'}})
 try{expect(again.find('[data-testid="new-user-guide"]').exists()).toBe(false)}finally{again.unmount()}
 const another=mount(NewUserGuide,{props:{userId:'two'}})
 try{expect(another.find('[data-testid="new-user-guide"]').exists()).toBe(true)}finally{another.unmount()}
})

it('still shows and dismisses when browser storage is unavailable',async()=>{
 const get=vi.spyOn(Storage.prototype,'getItem').mockImplementation(()=>{throw new Error('blocked')})
 const set=vi.spyOn(Storage.prototype,'setItem').mockImplementation(()=>{throw new Error('blocked')})
 const wrapper=mount(NewUserGuide,{props:{userId:'member'}})
 try{
  expect(wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(true)
  await wrapper.get('[data-testid="new-user-guide-dismiss"]').trigger('click')
  expect(wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(false)
 }finally{
  wrapper.unmount();get.mockRestore();set.mockRestore()
 }
})
