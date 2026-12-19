import type {VerificationEntry} from '../../api/verifications'

export function compareErrors(result?:Pick<VerificationEntry['result'],'points'|'verifiedCount'> & {metrics:Pick<VerificationEntry['result']['metrics'],'ratioMae'|'baselineRatioMae'>}){
 if(!result?.verifiedCount||result.points.filter(p=>p.state==='VERIFIED').length!==result.verifiedCount)return null
 const {ratioMae,baselineRatioMae}=result.metrics
 if(!ratioMae?.trim()||!baselineRatioMae?.trim())return null
 const model=Number(ratioMae),base=Number(baselineRatioMae)
 if(![model,base].every(v=>Number.isFinite(v)&&v>=0))return null
 const percent=(v:number)=>v.toLocaleString('zh-CN',{style:'percent',minimumFractionDigits:2,maximumFractionDigits:4})
 const roundedEqual=model!==base&&percent(model)===percent(base)
 const relation=roundedEqual
  ?'模型误差与不变价基线显示值相同（按原始精度略'+(model<base?'低':'高')+'）'
  :model<base?'模型误差低于不变价基线':model>base?'模型误差高于不变价基线':'模型误差与不变价基线相同'
 const verdict=roundedEqual?'两项误差显示值相同，按原始精度模型误差'+(model<base?'略小':'略大'):model<base?'模型平均误差更小':model>base?'模型平均误差更大，未胜过收盘价不变的假设':'两种方法平均误差相同'
 return {model:percent(model),base:percent(base),verdict,relation}
}
