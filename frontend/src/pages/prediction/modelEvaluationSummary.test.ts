import {describe,expect,it} from 'vitest'
import type {ModelEvaluation} from '../../api/models'
import type {PublishedModel} from '../../api/predictions'
import {summarizeModelEvaluation} from './modelEvaluationSummary'

const base:PublishedModel={modelId:'m',artifactId:'a',window:60,horizon:5,instruments:['SH600030'],recommended:false,featureDefinition:'six',trainingCutoff:'2023-12-31'}
const model=(evaluation:ModelEvaluation|undefined,extra:Partial<PublishedModel>={}):PublishedModel=>({...base,evaluation,...extra})

describe('model evaluation summary',()=>{
 it('maps the legacy validation period without inventing sample count or cutoff',()=>{
  const evaluation:ModelEvaluation={sourceHash:'b'.repeat(64),scope:'RETROSPECTIVE_DEVELOPMENT',seed:43,validationYear:2024,
   validationMae:'0.032066889107',validationBaselineMae:'0.032127719373',mae2025:'0.023785689846',mae2026:'0.031131867319',direction2026:'0.491454965358'}
  const summary=summarizeModelEvaluation(model(evaluation,{createdAt:'2026-10-05T06:05:09.290921Z'}),'SH600030')
  expect(summary).not.toBeNull()
  expect(summary).toMatchObject({scopeLabel:'2024 验证期（回顾性）',sampleCount:null,evaluationDate:'2026-10-05',dateLabel:'评价记录日期',comparison:'BELOW'})
  expect(summary!.relativeMae).toBe('0.032066889107')
  expect(summary!.baselineMae).toBe('0.032127719373')
  expect(summary!.relativeImprovement).toBeCloseTo((0.032127719373-0.032066889107)/0.032127719373,12)
  expect(summary!.note).not.toMatch(/方向|准确率|收益/)
 })

 it('uses the matching stock row from a pool evaluation',()=>{
  const evaluation:ModelEvaluation={sourceHash:'b'.repeat(64),scope:'STOCK_POOL',seed:43,pool:[
   {instrumentId:'SH600036',from:'2025-01-02',through:'2026-11-19',windows:79,mae:'0.014524980047',baselineMae:'0.014559340693',directionAccuracy:'0.521518987342'},
   {instrumentId:'SH601633',from:'2025-01-02',through:'2026-11-19',windows:80,mae:'0.019463588508',baselineMae:'0.019628224331',directionAccuracy:'0.544303797468'},
  ]}
  const pool=model(evaluation,{instruments:['SH600036','SH601633']})
  const first=summarizeModelEvaluation(pool,'SH600036')
  expect(first).toMatchObject({scopeLabel:'股票池逐股回测',sampleCount:79,relativeMae:'0.014524980047',baselineMae:'0.014559340693',periodFrom:'2025-01-02',periodThrough:'2026-11-19',evaluationDate:'2026-11-19',dateLabel:'评价截止日',comparison:'BELOW'})
  expect(summarizeModelEvaluation(pool,'SH601633')).toMatchObject({sampleCount:80,relativeMae:'0.019463588508'})
  expect(summarizeModelEvaluation(pool,'SZ000002')).toBeNull()
 })

 it('uses expansion windows and period end as the evaluation date',()=>{
  const evaluation:ModelEvaluation={sourceHash:'b'.repeat(64),scope:'STOCK_EXPANSION',seed:43,expansion:{
   instrumentId:'SH600519',from:'2025-01-02',through:'2026-11-18',windows:78,mae:'0.016158194956',baselineMae:'0.016350436449',directionAccuracy:'0.556410256410'}}
  const summary=summarizeModelEvaluation(model(evaluation,{instruments:['SH600519']}),'SH600519')
  expect(summary).toMatchObject({scopeLabel:'扩展股票回测',sampleCount:78,periodFrom:'2025-01-02',periodThrough:'2026-11-18',evaluationDate:'2026-11-18',dateLabel:'评价截止日',comparison:'BELOW'})
  expect(summary!.relativeImprovement).toBeCloseTo((0.016350436449-0.016158194956)/0.016350436449,12)
  expect(summarizeModelEvaluation(model(evaluation,{instruments:['SH600519']}),'SH600030')).toBeNull()
 })

 it('uses holdout counts and dates for rolling models',()=>{
  const evaluation:ModelEvaluation={sourceHash:'b'.repeat(64),scope:'ROLLING_OUT_OF_SAMPLE',seed:42,
   validationMae:'0.02',validationBaselineMae:'0.021',rolling:{datasetHash:'d'.repeat(64),holdoutMae:'0.023',holdoutBaselineMae:'0.022',holdoutDirection:'0.49',holdoutWindows:593}}
  const summary=summarizeModelEvaluation(model(evaluation,{holdout:{from:'2025-07-01',through:'2026-09-24'}}),'SH600030')
  expect(summary).toMatchObject({scopeLabel:'滚动留出期',sampleCount:593,relativeMae:'0.023',baselineMae:'0.022',periodFrom:'2025-07-01',periodThrough:'2026-09-24',evaluationDate:'2026-09-24',comparison:'ABOVE'})
  expect(summary!.relativeImprovement).toBeLessThan(0)
 })

 it('leaves baseline comparison unknown when the baseline is zero and hides unsupported scopes',()=>{
  const zero:ModelEvaluation={sourceHash:'b'.repeat(64),scope:'STOCK_EXPANSION',seed:43,expansion:{
   instrumentId:'SH600030',from:'2025-01-02',through:'2026-11-18',windows:78,mae:'0.01',baselineMae:'0',directionAccuracy:'0.5'}}
  const summary=summarizeModelEvaluation(model(zero),'SH600030')
  expect(summary).toMatchObject({comparison:'UNKNOWN',relativeImprovement:null,relativeMae:'0.01',baselineMae:'0'})
  expect(summarizeModelEvaluation(model({sourceHash:'b'.repeat(64),scope:'HK_LSTM_OFFLINE',seed:0}),'HK00700')).toBeNull()
  expect(summarizeModelEvaluation(model(undefined),'SH600030')).toBeNull()
 })
})
