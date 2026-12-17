import {mount} from '@vue/test-utils'
import {expect,it} from 'vitest'
import TechnicalDetails from './TechnicalDetails.vue'

it('keeps the raw detail collapsed by default',()=>{
 const wrapper=mount(TechnicalDetails,{props:{value:'MODEL_NOT_PUBLISHED'}})
 try{
  expect(wrapper.get('details').attributes('open')).toBeUndefined()
  expect(wrapper.get('summary').text()).toBe('技术详情')
  expect(wrapper.text()).toContain('MODEL_NOT_PUBLISHED')
 }finally{wrapper.unmount()}
})
