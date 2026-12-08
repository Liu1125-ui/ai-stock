import {defineComponent} from 'vue'
import {flushPromises,mount} from '@vue/test-utils'
import {expect,it,vi} from 'vitest'
import {usePredictionCatalog} from './predictionCatalog'
import type {Summary} from '../../api/market'

vi.mock('../../api/predictions',()=>({
  publishedModels:vi.fn(async()=>({items:[{}]})),
  supportsFiveDayPrediction:vi.fn(()=>true),
}))

it('distinguishes prepared AKShare input and respects an available primary source',async()=>{
  let catalogue!:ReturnType<typeof usePredictionCatalog>
  const view=mount(defineComponent({
    setup(){catalogue=usePredictionCatalog();return()=>null},
  }))
  try {
    await flushPromises()
    const id='SZ000002'
    const primary={instrumentId:id,state:'AVAILABLE',forecastReadiness:'READY'} as Summary
    expect(catalogue.reason(id,undefined,'MODEL_UNAVAILABLE')).toContain('暂缺适用模型')
    expect(catalogue.reason(id,undefined,'INSUFFICIENT_HISTORY')).toContain('60')
    expect(catalogue.reason(id,undefined,'CALENDAR_UNAVAILABLE')).toContain('未来交易日')
    expect(catalogue.canSubmit(id)).toBe(false)
    expect(catalogue.canSubmit(id,primary)).toBe(true)
    expect(catalogue.reason(id,primary,'MODEL_UNAVAILABLE')).toBe('五日预测输入已就绪')
    expect(catalogue.reason(id,{...primary,forecastReadiness:'STALE'},'MODEL_UNAVAILABLE')).toContain('行情待更新')
  } finally {view.unmount()}
})
