import {describe,expect,it} from 'vitest'
import {mount} from '@vue/test-utils'
import ChartToolbar from './ChartToolbar.vue'
import type {DailyPoint} from '../../api/market'

const bars:DailyPoint[]=[
 {date:'2026-09-23',open:'10.00',high:'10.50',low:'9.80',close:'10.00',volumeShares:'100000',amountYuan:'1000000',ma5:'10.10',ma10:'9.90',ma20:'9.70',dif:'0.02',dea:'0.01',macd:'0.02',rsi14:'55.50',tradeStatus:1},
 {date:'2026-09-24',open:'10.00',high:'10.60',low:'9.90',close:'10.50',volumeShares:'200000',amountYuan:'2100000',ma5:'10.20',ma10:'10.00',ma20:'9.80',dif:'0.15',dea:'0.10',macd:'0.10',rsi14:'62.30',tradeStatus:1},
]
const settings={showMa:true,showVolume:true,showMacd:true,showRsi:true,showMarkPoint:false}

describe('ChartToolbar',()=>{
 it.each(['SHE510300','SZE159919'])('keeps milliyuan changes for %s',instrumentId=>{
  const quotes=bars.map((bar,i)=>({...bar,close:i?'4.246':'4.245'}))
  const wrapper=mount(ChartToolbar,{props:{instrumentId,period:'1m',settings,bars:quotes,activeIndex:null}})
  expect(wrapper.text()).toContain('4.246')
  expect(wrapper.text()).toContain('+0.001')
 })
 it('switches periods and toggles overlays through update events',async()=>{
  const wrapper=mount(ChartToolbar,{props:{period:'1m',settings,bars,activeIndex:null}})
  const periods=wrapper.findAll('.period-switch button')
  expect(periods.map(b=>b.text())).toEqual(['近1月','近3月','近6月','近1年','全部'])
  await periods[3].trigger('click')
  expect(wrapper.emitted('update:period')?.[0]).toEqual(['1y'])
  const volume=wrapper.findAll('.indicator-toggles input')[1]
  await volume.setValue(false)
  expect(wrapper.emitted('update:settings')?.[0]).toEqual([{...settings,showVolume:false}])
  await wrapper.setProps({period:'all'})
  expect(wrapper.get('.window-note').text()).toContain('近 12 个月')
 })
 it('shows latest and crosshair OHLC readouts with indicators',async()=>{
  const wrapper=mount(ChartToolbar,{props:{period:'1m',settings,bars,activeIndex:null}})
  expect(wrapper.get('[data-test="chart-readout"]').text()).toContain('最新 K 线 · 2026-09-24')
  expect(wrapper.text()).toContain('+0.50')
  expect(wrapper.text()).toContain('+5.00%')
  expect(wrapper.text()).toContain('10.20')
  expect(wrapper.text()).toContain('62.30')
  await wrapper.setProps({activeIndex:0})
  expect(wrapper.get('[data-test="chart-readout"]').text()).toContain('十字线 · 2026-09-23')
  expect(wrapper.text()).toContain('前收缺失')
 })
 it('explicitly shows suspension instead of fake indicator numbers',()=>{
  const halted={...bars[1]!,tradeStatus:0,ma5:null,macd:null,rsi14:null}
  const wrapper=mount(ChartToolbar,{props:{period:'1m',settings,bars:[bars[0]!,halted],activeIndex:1}})
  expect(wrapper.get('.halt-badge').text()).toBe('停牌')
  const readout=wrapper.get('[data-test="chart-readout"]').text()
  expect(readout).toContain('停牌')
  expect(readout).not.toContain('+0.50')
  wrapper.unmount()
  const missing={...bars[1]!,tradeStatus:1,ma5:null,ma10:null,ma20:null,macd:null,rsi14:null}
  const second=mount(ChartToolbar,{props:{period:'1m',settings,bars:[bars[0]!,missing],activeIndex:1}})
  expect(second.text()).toContain('样本不足')
  second.unmount()
 })
})