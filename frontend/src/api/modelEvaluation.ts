import {request} from './auth'

/** F 批 29/32：模型对照与模型适用范围，只读聚合，不做优劣判断与排名。 */
export interface ComparisonItem{
  modelId:string
  artifactId:string
  manifestHash:string
  scope:string
  scopeLabel:string
  instrumentId:string|null
  sampleCount:number
  modelMae:string
  baselineMae:string
  periodFrom:string|null
  periodThrough:string|null
  registeredAt:string
}
export interface ExcludedModel{modelId:string;artifactId:string;reason:string}
export interface ModelComparisonView{ruleVersion:string;notice:string;items:ComparisonItem[];excluded:ExcludedModel[]}

export interface ApplicabilityGroup{
  modelId:string
  artifactId:string
  marketState:string
  marketStateLabel:string
  sampleCount:number
  verifiedPointCount:number
  avgNormalizedMae:string
  avgBaselineNormalizedMae:string|null
  insufficient:boolean
  note:string
}
export interface ApplicabilityView{
  ruleVersion:string
  notice:string
  marketStateRule:string
  minSamples:number
  groups:ApplicabilityGroup[]
  verifiedRecords:number
  classifiedRecords:number
  unclassifiedRecords:number
  unclassifiedReasons:Record<string,number>
}

const base='/model-evaluation'
export const modelComparison=()=>request<ModelComparisonView>(base+'/comparison')
export const modelApplicability=()=>request<ApplicabilityView>(base+'/applicability')
