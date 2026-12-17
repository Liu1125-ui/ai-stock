import type {ModelEvaluation} from '../../api/models'
import type {PublishedModel} from '../../api/predictions'

export type EvaluationComparison='BELOW'|'ABOVE'|'EQUAL'|'UNKNOWN'
export interface ModelEvaluationSummary {
  scopeLabel:string
  sampleCount:number|null
  sampleUnit:string
  relativeMae:string
  baselineMae:string
  relativeImprovement:number|null
  comparison:EvaluationComparison
  periodFrom:string|null
  periodThrough:string|null
  evaluationDate:string|null
  dateLabel:string
  note:string
}
const SAMPLE_UNIT='个五日窗口'
const DEFAULT_NOTE='历史评价来自模型登记记录，属于回顾性验证，不代表未来表现。'
const LEGACY_NOTE='旧版评价未记录窗口数和评价截止日；样本数显示为未记录，评价日期取模型登记时间。'

function metric(value:string|undefined|null):number|null{
  if(value===undefined||value===null||value.trim()==='')return null
  const parsed=Number(value)
  return Number.isFinite(parsed)&&parsed>=0?parsed:null
}
function isoDate(value:string|undefined|null):string|null{
  return typeof value==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(value)?value:null
}
function count(value:number|undefined):number|null{
  return typeof value==='number'&&Number.isInteger(value)&&value>=0?value:null
}
function build(input:{scopeLabel:string;sampleCount:number|null;relativeMae:string|undefined;baselineMae:string|undefined;periodFrom?:string|undefined;periodThrough?:string|undefined;evaluationDate?:string|undefined;dateLabel:string;note?:string}):ModelEvaluationSummary|null{
  const modelMae=metric(input.relativeMae),baselineMae=metric(input.baselineMae)
  if(modelMae===null||baselineMae===null)return null
  const relativeImprovement=baselineMae>0?(baselineMae-modelMae)/baselineMae:null
  const comparison:EvaluationComparison=relativeImprovement===null?'UNKNOWN':relativeImprovement>0?'BELOW':relativeImprovement<0?'ABOVE':'EQUAL'
  return {
    scopeLabel:input.scopeLabel,
    sampleCount:input.sampleCount,
    sampleUnit:SAMPLE_UNIT,
    relativeMae:input.relativeMae!.trim(),
    baselineMae:input.baselineMae!.trim(),
    relativeImprovement,
    comparison,
    periodFrom:isoDate(input.periodFrom),
    periodThrough:isoDate(input.periodThrough),
    evaluationDate:isoDate(input.evaluationDate),
    dateLabel:input.dateLabel,
    note:input.note??DEFAULT_NOTE,
  }
}
function legacySummary(evaluation:ModelEvaluation,model:PublishedModel):ModelEvaluationSummary|null{
  const label=evaluation.validationYear?`${evaluation.validationYear} 验证期（回顾性）`:'回顾性验证期'
  return build({
    scopeLabel:label,
    sampleCount:null,
    relativeMae:evaluation.validationMae,
    baselineMae:evaluation.validationBaselineMae,
    evaluationDate:model.createdAt?.slice(0,10),
    dateLabel:'评价记录日期',
    note:LEGACY_NOTE,
  })
}
export function summarizeModelEvaluation(model:PublishedModel,instrumentId:string):ModelEvaluationSummary|null{
  const evaluation=model.evaluation
  if(!evaluation)return null
  if(evaluation.pool){
    const row=evaluation.pool.find(item=>item.instrumentId===instrumentId)
    if(!row)return null
    return build({
      scopeLabel:evaluation.scope==='AKSHARE_SOURCE_REVIEW'?'AKShare 来源复核':'股票池逐股回测',
      sampleCount:count(row.windows),
      relativeMae:row.mae,
      baselineMae:row.baselineMae,
      periodFrom:row.from,
      periodThrough:row.through,
      evaluationDate:row.through,
      dateLabel:'评价截止日',
    })
  }
  if(evaluation.expansion){
    const row=evaluation.expansion
    if(row.instrumentId!==instrumentId)return null
    return build({
      scopeLabel:'扩展股票回测',
      sampleCount:count(row.windows),
      relativeMae:row.mae,
      baselineMae:row.baselineMae,
      periodFrom:row.from,
      periodThrough:row.through,
      evaluationDate:row.through,
      dateLabel:'评价截止日',
    })
  }
  if(evaluation.rolling){
    return build({
      scopeLabel:'滚动留出期',
      sampleCount:count(evaluation.rolling.holdoutWindows),
      relativeMae:evaluation.rolling.holdoutMae,
      baselineMae:evaluation.rolling.holdoutBaselineMae,
      periodFrom:model.holdout?.from,
      periodThrough:model.holdout?.through,
      evaluationDate:model.holdout?.through,
      dateLabel:'评价截止日',
    })
  }
  if(evaluation.validationMae!==undefined&&evaluation.validationBaselineMae!==undefined)
    return legacySummary(evaluation,model)
  return null
}
