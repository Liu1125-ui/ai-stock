/**
 * F 批模型研究展示纯函数：误差比率以定长小数字符串给出，
 * 这里用 BigInt 做「比率 → 百分比（固定 4 位）」换算，不使用浮点，也不做优劣判断。
 */

const SCALE_DIGITS=18
const SCALE=10n**18n
/** 百分点保留 4 位：比率 scale 为 1e-18，乘 100 换算为百分点后再乘 1e4，即除以 1e12。 */
const PERCENT_DIVISOR=10n**12n

/** 解析比率字符串为「以 1e-4 百分点为单位」的整数；非法返回 null。 */
export function percentUnits(value:string|null|undefined):bigint|null{
  if(value===null||value===undefined)return null
  const text=value.trim()
  const matched=/^(-?)(\d+)(?:\.(\d+))?$/.exec(text)
  if(!matched)return null
  const fraction=matched[3]??''
  if(fraction.length>SCALE_DIGITS)return null
  const magnitude=BigInt(matched[2])*SCALE+BigInt(fraction.padEnd(SCALE_DIGITS,'0'))
  const numerator=matched[1]==='-'?-magnitude:magnitude
  const absolute=numerator<0n?-numerator:numerator
  const rounded=(absolute+PERCENT_DIVISOR/2n)/PERCENT_DIVISOR
  return numerator<0n?-rounded:rounded
}

/** 比率字符串 → 百分比文本，固定 4 位小数；空值或非法值显示「—」。 */
export function formatRatioPercent(value:string|null|undefined):string{
  const units=percentUnits(value)
  if(units===null)return '—'
  const negative=units<0n
  const absolute=negative?-units:units
  const whole=absolute/10000n
  const rest=absolute%10000n
  const sign=negative&&absolute>0n?'-':''
  return sign+whole.toString()+'.'+rest.toString().padStart(4,'0')+'%'
}

/** 模型与价格不变基线的误差差值（百分点），只描述差距，不判断优劣。 */
export function maeDifference(modelMae:string|null|undefined,baselineMae:string|null|undefined):string{
  const model=percentUnits(modelMae),baseline=percentUnits(baselineMae)
  if(model===null||baseline===null)return '暂无对照数据'
  const gap=model-baseline
  if(gap===0n)return '与基线相同'
  const absolute=gap<0n?-gap:gap
  const text=(absolute/10000n).toString()+'.'+(absolute%10000n).toString().padStart(4,'0')
  return `比基线${gap>0n?'高':'低'} ${text} 个百分点`
}

/** 样本不足的分组只列统计，不作判断。 */
export function applicabilityNote(insufficient:boolean):string{
  return insufficient?'样本不足（少于 10 条），仅列统计，不作优劣判断':'仅作历史统计，不判断优劣或未来表现'
}

/** 区间文本，缺失时显示「—」。 */
export function periodLabel(from:string|null|undefined,through:string|null|undefined):string{
  if(!from&&!through)return '—'
  return (from??'—')+' 至 '+(through??'—')
}
