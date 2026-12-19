import {afterEach,describe,expect,it,vi} from 'vitest'
import {mount} from '@vue/test-utils'
import {nextTick} from 'vue'
import InfoTip from './InfoTip.vue'

describe('InfoTip',()=>{
 afterEach(()=>{document.body.innerHTML=''})
 it('opens a popover with full aria linkage, closes on Escape and returns focus',async()=>{
  const wrapper=mount(InfoTip,{props:{label:'口径说明'},slots:{default:'<p>静态说明原文</p>'},attachTo:document.body})
  const trigger=wrapper.get('button.info-tip-trigger')
  expect(trigger.attributes('aria-expanded')).toBe('false')
  const regionId=trigger.attributes('aria-controls')!
  const region=wrapper.get('#'+regionId)
  expect(region.attributes('role')).toBe('region')
  expect(region.isVisible()).toBe(false)
  await trigger.trigger('click')
  expect(trigger.attributes('aria-expanded')).toBe('true')
  expect(region.isVisible()).toBe(true)
  expect(region.text()).toContain('静态说明原文')
  await trigger.trigger('keydown',{key:'Escape'})
  expect(trigger.attributes('aria-expanded')).toBe('false')
  expect(region.isVisible()).toBe(false)
  expect(document.activeElement).toBe(trigger.element)
  wrapper.unmount()
 })
 it('closes on outside pointerdown without stealing focus and closes via close button',async()=>{
  const wrapper=mount(InfoTip,{props:{label:'规则'},slots:{default:'说明'},attachTo:document.body})
  const trigger=wrapper.get('button.info-tip-trigger')
  await trigger.trigger('click')
  expect(wrapper.get('.info-tip-popover').isVisible()).toBe(true)
  const outside=document.createElement('button');document.body.appendChild(outside)
  outside.dispatchEvent(new Event('pointerdown',{bubbles:true}))
  await nextTick()
  expect(wrapper.get('.info-tip-popover').isVisible()).toBe(false)
  expect(document.activeElement).not.toBe(trigger.element)
  await trigger.trigger('click')
  await wrapper.get('button.info-tip-close').trigger('click')
  expect(wrapper.get('.info-tip-popover').isVisible()).toBe(false)
  expect(document.activeElement).toBe(trigger.element)
  wrapper.unmount()
 })
 it('renders the details variant as a native collapsible disclosure',async()=>{
  const wrapper=mount(InfoTip,{props:{variant:'details',summary:'口径与风险说明',label:'排行口径'},slots:{default:'<p>折叠正文</p>'}})
  const details=wrapper.get('details')
  expect(details.get('summary').text()).toBe('口径与风险说明')
  const region=details.get('[role="region"]')
  expect(region.attributes('aria-label')).toBe('口径与风险说明')
  expect(region.text()).toContain('折叠正文')
  await details.get('summary').trigger('click')
  expect((details.element as HTMLDetailsElement).open).toBe(true)
  wrapper.unmount()
 })
})