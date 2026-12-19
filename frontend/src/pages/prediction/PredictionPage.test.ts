import {mount,flushPromises} from '@vue/test-utils'
import {describe,it,expect,vi,beforeEach} from 'vitest'
import ElementPlus from 'element-plus'
import {createPinia,setActivePinia} from 'pinia'
import {useAuthStore} from '../../stores/auth'
import PredictionPage from './PredictionPage.vue'
import * as api from '../../api/predictions'
import { instrument } from '../../api/market'
const routeState=vi.hoisted(()=>({params:{id:'SH600030'},query:{from:'/watchlist?page=2'}}))
vi.mock('vue-router',()=>({useRoute:()=>routeState}))
vi.mock('../../api/predictions',async importOriginal=>({...await importOriginal<typeof import('../../api/predictions')>(),publishedModels:vi.fn(),createPrediction:vi.fn(),prediction:vi.fn()}))
vi.mock('../../api/market',()=>({instrument:vi.fn()}))
const availableStock={instrumentId:'SH600030',summary:{state:'AVAILABLE',lastTradeDate:'2026-10-23',freshness:'FRESH'}} as Awaited<ReturnType<typeof instrument>>
beforeEach(()=>{routeState.params.id="SH600030";vi.clearAllMocks();vi.mocked(instrument).mockResolvedValue(availableStock);sessionStorage.clear();setActivePinia(createPinia());useAuthStore().profile={userId:'user-one',role:'USER'} as never})
describe('five day prediction',()=>{
 for(const native of [false,true]) it('identifies general predictions and prefers native models, native='+native,async()=>{
   const pooled={modelId:'33333333-3333-3333-3333-333333333333',artifactId:'pool',window:60,horizon:5,instruments:['SH600036'],experimentalInstruments:['SH600030'],recommended:true,featureDefinition:'six',trainingCutoff:'2023-12-31'}
   const own={...pooled,modelId:'44444444-4444-4444-4444-444444444444',recommended:false,instruments:['SH600030'],experimentalInstruments:[]}
   vi.mocked(api.publishedModels).mockResolvedValue({items:native?[pooled,own]:[pooled],headRevision:1})
   vi.mocked(api.createPrediction).mockRejectedValue(new Error('连接失败'))
   const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true}}})
   await flushPromises()
   expect(w.text().includes('实验性跨股票预测')).toBe(!native)
   expect(api.createPrediction).not.toHaveBeenCalled()
   await w.get('[data-test="predict"]').trigger('click')
   await flushPromises()
   expect(vi.mocked(api.createPrediction).mock.calls[0][0].modelId).toBe(native?own.modelId:pooled.modelId)
   w.unmount()
 })
 it('explains empty published catalog without allowing a request',async()=>{vi.mocked(api.publishedModels).mockResolvedValue({items:[],headRevision:0});const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:{template:'<a><slot/></a>'}}}});await flushPromises();expect(w.text()).toContain('暂无已发布');expect(w.get('[data-test="predict"]').attributes('disabled')).toBeDefined();expect(w.text()).toContain('历史评价中模型并非在每个样本都优于价格不变基线');expect(w.text()).toContain('搜索其他股票');expect(api.createPrediction).not.toHaveBeenCalled();w.unmount()})
 it('keeps original operation on uncertain network outcome and clears display on account change',async()=>{vi.mocked(api.publishedModels).mockResolvedValue({items:[{modelId:'33333333-3333-3333-3333-333333333333',artifactId:'fixture',window:60,horizon:5,instruments:['SH600030'],recommended:true,featureDefinition:'six',trainingCutoff:'2023-12-31'}],headRevision:1});vi.mocked(api.createPrediction).mockRejectedValue(new Error('连接失败'));const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true}}});await flushPromises();await w.get('[data-test="predict"]').trigger('click');await flushPromises();const first=vi.mocked(api.createPrediction).mock.calls[0][0];await w.get('[data-test="predict"]').trigger('click');await flushPromises();expect(vi.mocked(api.createPrediction).mock.calls[1][0]).toEqual(first);expect(first.horizon).toBe(5);useAuthStore().profile={userId:'user-two',role:'USER'} as never;await flushPromises();expect(w.text()).not.toContain('连接失败');w.unmount()})
})
it('clears a prior successful curve before starting another prediction that fails',async()=>{
 const {default:PredictionResult}=await import('./PredictionResult.vue');const base={modelId:'33333333-3333-3333-3333-333333333333',artifactId:'fixture',window:60,horizon:5,instruments:['SH600030'],recommended:true,featureDefinition:'six',trainingCutoff:'2023-12-31'}
 vi.mocked(api.publishedModels).mockResolvedValue({items:[base],headRevision:1});vi.mocked(api.createPrediction).mockResolvedValueOnce({predictionId:'old-success',state:'SUCCEEDED'} as api.PredictionRecord).mockRejectedValueOnce(new Error('本次连接失败'))
 const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,PredictionResult:{props:['record'],template:'<p data-test="result">{{record.predictionId}}</p>'}}}});await flushPromises();await w.get('[data-test="predict"]').trigger('click');await flushPromises();expect(w.get('[data-test="result"]').text()).toBe('old-success');await w.get('[data-test="predict"]').trigger('click');await flushPromises();expect(w.find('[data-test="result"]').exists()).toBe(false);w.unmount();void PredictionResult
})

it('opens the preselected stock and enables the return to its watchlist page without creating a request',async()=>{
 vi.mocked(api.publishedModels).mockResolvedValue({items:[],headRevision:0})
 const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:{
  props:['to'],template:'<a :data-page="to.query?.page"><slot/></a>',
 }}}})
 await flushPromises()
 expect(w.text()).toContain('SH600030 · 五交易日预测')
 expect(w.get('a[data-page="2"]').text()).toContain('返回自选股')
 expect(api.createPrediction).not.toHaveBeenCalled()
 w.unmount()
})

it('uses a read-only request to check a known running prediction',async()=>{
 const model={modelId:'m',artifactId:'fixture',window:60,horizon:5,instruments:['SH600030'],recommended:true,featureDefinition:'six',trainingCutoff:'2023-12-31'}
 const running={predictionId:'known',state:'RUNNING',expiresAt:'2026-11-17T11:00:00Z'} as api.PredictionRecord
 vi.mocked(api.publishedModels).mockResolvedValue({items:[model],headRevision:1})
 vi.mocked(api.createPrediction).mockResolvedValue(running)
 vi.mocked(api.prediction).mockResolvedValue({...running,state:'SUCCEEDED'})
 const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,PredictionResult:true}}})
 try{
  await flushPromises()
  await w.get('[data-test="predict"]').trigger('click')
  await flushPromises()
  expect(w.get('[data-test="predict"]').text()).toBe('查询原预测状态')
  await w.get('[data-test="predict"]').trigger('click')
  await flushPromises()
  expect(api.prediction).toHaveBeenCalledWith('known')
  expect(api.createPrediction).toHaveBeenCalledTimes(1)
 }finally{w.unmount()}
})

it('recovers a known prediction on return without resubmitting it',async()=>{
 const model={modelId:'m',artifactId:'fixture',window:60,horizon:5,instruments:['SH600030'],recommended:true,featureDefinition:'six',trainingCutoff:'2023-12-31'}
 const predictionId='11111111-1111-1111-1111-111111111111'
 const running={predictionId,state:'RUNNING'} as api.PredictionRecord
 vi.mocked(api.publishedModels).mockResolvedValue({items:[model],headRevision:1})
 vi.mocked(api.createPrediction).mockResolvedValue(running)
 vi.mocked(api.prediction).mockResolvedValue({...running,state:'SUCCEEDED'})
 const open=()=>mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,PredictionResult:{props:['record'],template:'<p data-test="result">{{record.state}}</p>'}}}})
 const first=open()
 await flushPromises()
 await first.get('[data-test="predict"]').trigger('click')
 await flushPromises()
 first.unmount()
 const second=open()
 try{
  await flushPromises()
  expect(api.prediction).toHaveBeenCalledWith(predictionId)
  expect(api.createPrediction).toHaveBeenCalledTimes(1)
  expect(second.get('[data-test="result"]').text()).toBe('SUCCEEDED')
 }finally{second.unmount()}
})

it('checks published market availability before allowing a new forecast',async()=>{
 const model={modelId:'m',artifactId:'fixture',window:60,horizon:5,instruments:['SH600030'],recommended:true,featureDefinition:'six',trainingCutoff:'2023-12-31'}
 vi.mocked(api.publishedModels).mockResolvedValue({items:[model],headRevision:1})
 vi.mocked(instrument).mockResolvedValue({...availableStock,summary:{...availableStock.summary,state:'NO_DATA',lastTradeDate:null}})
 const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,PredictionResult:true}}})
 try{
  await flushPromises()
  expect(instrument).toHaveBeenCalledWith('SH600030')
  expect(w.text()).toContain('暂无已发布行情')
  expect(w.get('[data-test="predict"]').attributes('disabled')).toBeDefined()
  expect(api.createPrediction).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

it('submits only once while the same request is in flight',async()=>{
 const model={modelId:'m',artifactId:'fixture',window:60,horizon:5,instruments:['SH600030'],recommended:true,featureDefinition:'six',trainingCutoff:'2023-12-31'}
 vi.mocked(api.publishedModels).mockResolvedValue({items:[model],headRevision:1})
 let complete!:(record:api.PredictionRecord)=>void
 vi.mocked(api.createPrediction).mockReturnValue(new Promise(resolve=>{complete=resolve}))
 const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,PredictionResult:true}}})
 try{
  await flushPromises()
  const submit=w.get('[data-test="predict"]')
  await Promise.all([submit.trigger('click'),submit.trigger('click')])
  expect(api.createPrediction).toHaveBeenCalledTimes(1)
  expect(w.text()).toContain('正在准备预测输入')
  complete({predictionId:'done',state:'SUCCEEDED'} as api.PredictionRecord)
  await flushPromises()
 }finally{w.unmount()}
})

it('offers the Tencent quote page without requesting forecast preparation or recovery',async()=>{
 routeState.params.id='HK00700'
 vi.mocked(api.prediction).mockResolvedValue({state:'SUCCEEDED'} as api.PredictionRecord)
 const operationId='11111111-1111-1111-1111-111111111111'
 sessionStorage.setItem('aistock:prediction-request:user-one:HK00700',JSON.stringify({
  operationId,modelId:operationId,predictionId:operationId,instrumentId:'HK00700',horizon:5
 }))
 const view=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:{
  props:['to'],template:'<a :href="typeof to===\'string\'?to:to.path"><slot/></a>',
 }}}})
 try{
  await flushPromises()
  expect(view.text()).toContain('腾讯控股暂不支持五日预测')
  expect(view.get('a[href="/market/HK00700"]').text()).toContain('查看腾讯控股行情')
  expect(view.find('[data-test="predict"]').exists()).toBe(false)
  expect(api.publishedModels).not.toHaveBeenCalled()
  expect(instrument).not.toHaveBeenCalled()
  expect(api.prediction).not.toHaveBeenCalled()
  expect(api.createPrediction).not.toHaveBeenCalled()
 }finally{view.unmount()}
})

const legacyModel:api.PublishedModel={
 modelId:'legacy-1',artifactId:'legacy-fixture',window:60,horizon:5,instruments:['SH600030'],recommended:true,featureDefinition:'six',trainingCutoff:'2023-12-31',
 createdAt:'2026-10-05T06:05:09.290921Z',
 evaluation:{sourceHash:'b'.repeat(64),scope:'RETROSPECTIVE_DEVELOPMENT',seed:43,validationYear:2024,validationMae:'0.032066889107',validationBaselineMae:'0.032127719373',mae2025:'0.023785689846',mae2026:'0.031131867319',direction2026:'0.491454965358'}
}
const expansionModel:api.PublishedModel={
 modelId:'expansion-1',artifactId:'expansion-fixture',window:60,horizon:5,instruments:['SH600030'],recommended:false,featureDefinition:'six',trainingCutoff:'2023-12-31',
 createdAt:'2026-11-19T08:38:13.844750Z',
 evaluation:{sourceHash:'b'.repeat(64),scope:'STOCK_EXPANSION',seed:43,expansion:{instrumentId:'SH600030',from:'2025-01-02',through:'2026-11-18',windows:78,mae:'0.016158194956',baselineMae:'0.016350436449',directionAccuracy:'0.556410256410'}}
}

it('shows the selected legacy model evaluation without inventing sample counts or accuracy',async()=>{
 vi.mocked(api.publishedModels).mockResolvedValue({items:[legacyModel],headRevision:1})
 const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,PredictionResult:true}}})
 try{
  await flushPromises()
  const summary=w.get('[data-test="model-evaluation-summary"]')
  expect(summary.text()).toContain('模型评价摘要')
  expect(summary.text()).toContain('2024 验证期（回顾性）')
  expect(summary.text()).toContain('样本数')
  expect(summary.text()).toContain('未记录')
  expect(summary.text()).toContain('相对 MAE')
  expect(summary.text()).toContain('3.2067%')
  expect(summary.text()).toContain('价格不变基线 MAE')
  expect(summary.text()).toContain('3.2128%')
  expect(summary.text()).toContain('2026-10-05（评价记录日期）')
  expect(summary.text()).not.toMatch(/方向|准确率|收益/)
 }finally{w.unmount()}
})

it('updates the evaluation summary when another model is selected',async()=>{
 vi.mocked(api.publishedModels).mockResolvedValue({items:[legacyModel,expansionModel],headRevision:1})
 const selectStubs={
  ElSelect:{props:['modelValue'],emits:['update:modelValue'],template:'<select :value="modelValue" @change="$emit(\'update:modelValue\', $event.target.value)"><slot/></select>'},
  ElOption:{props:['value','label'],template:'<option :value="value">{{label}}</option>'},
 }
 const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,PredictionResult:true,...selectStubs}}})
 try{
  await flushPromises()
  expect(w.get('[data-test="model-evaluation-summary"]').text()).toContain('2024 验证期（回顾性）')
  await w.get('select').setValue('expansion-1')
  await flushPromises()
  const text=w.get('[data-test="model-evaluation-summary"]').text()
  expect(text).toContain('扩展股票回测')
  expect(text).toContain('78 个五日窗口')
  expect(text).toContain('1.6158%')
  expect(text).toContain('1.6350%')
  expect(text).toContain('1.18%')
  expect(text).toContain('2026-11-18（评价截止日）')
  expect(text).not.toMatch(/方向|准确率|收益/)
 }finally{w.unmount()}
})

it('explains when the selected model has no displayable historical evaluation',async()=>{
 vi.mocked(api.publishedModels).mockResolvedValue({items:[{
  ...legacyModel,evaluation:{sourceHash:'b'.repeat(64),scope:'HK_LSTM_OFFLINE',seed:0},
 }],headRevision:1})
 const w=mount(PredictionPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,PredictionResult:true}}})
 try{
  await flushPromises()
  expect(w.get('[data-test="model-evaluation-summary"]').text()).toContain('暂无可展示的历史评价摘要')
 }finally{w.unmount()}
})
