/** Display-only decimal rounding; never changes the API's original string. */
export function formatDecimal(raw:string|null|undefined,places:number):string{
 if(raw===null||raw===undefined)return '—'
 if(!/^-?\d+(\.\d+)?$/.test(raw)||places<0||places>12)return raw
 const negative=raw.startsWith('-'),unsigned=negative?raw.slice(1):raw
 const [whole,fraction='']=unsigned.split('.')
 const padded=fraction.padEnd(places+1,'0')
 let shifted=BigInt((whole||'0')+padded.slice(0,places))
 if(padded[places]>='5')shifted+=1n
 const digits=shifted.toString().padStart(places+1,'0')
 const value=places?digits.slice(0,-places)+'.'+digits.slice(-places):digits
 return (negative&&shifted!==0n?'-':'')+value
}

export type QuoteUnit='STOCK'|'INDEX'|'ETF'|'HK'|string|null|undefined

/**
 * 行情展示精度：A 股股票/指数 2 位，ETF 3 位，港股最多 3 位且至少保留 2 位。
 * 只用于界面显示，原始值仍由 title 或接口保留。
 */
export function formatQuotePrice(value:string|null|undefined,unit?:QuoteUnit):string{
 if(value===null||value===undefined||value==='')return '—'
 if(!/^-?\d+(\.\d+)?$/.test(value))return value
 const key=(unit||'').toUpperCase()
 if(key==='ETF'||key==='FUND')return formatDecimal(value,3)
 if(key==='HK'||key==='HKD'){
  const fraction=(value.replace(/^-/,'').split('.')[1]||'').replace(/0+$/,'')
  return formatDecimal(value,fraction.length>2?3:2)
 }
 return formatDecimal(value,2)
}

/**
 * 统一涨跌幅：显式正号、两位小数、零不带符号；极小的负数四舍五入为零时输出 0.00%，
 * 避免出现 -0.00% 或 -0.0% 之类的误导展示。
 */
export function formatChangePercent(value:string|null|undefined):string{
 if(value===null||value===undefined||value==='')return '—'
 if(!/^-?\d+(\.\d+)?$/.test(value))return value
 const negative=value.startsWith('-')
 const rounded=formatDecimal(negative?value.slice(1):value,2)
 if(rounded==='0.00')return '0.00%'
 return (negative?'-':'+')+rounded+'%'
}

export type QuoteDirection='up'|'down'|'flat'|'unknown'

export function quoteDirection(value:string|null|undefined):QuoteDirection{
 if(value===null||value===undefined||value===''||!/^-?\d+(\.\d+)?$/.test(value))return 'unknown'
 const rounded=formatDecimal(value,2)
 if(rounded==='0.00')return 'flat'
 return value.startsWith('-')?'down':'up'
}

export function quoteDirectionArrow(value:string|null|undefined):string{
 const direction=quoteDirection(value)
 return direction==='up'?'▲':direction==='down'?'▼':''
}

export function groupInteger(value:string):string{
 const negative=value.startsWith('-')
 const digits=(negative?value.slice(1):value).replace(/\B(?=(\d{3})+(?!\d))/g,',')
 return (negative?'-':'')+digits
}

/**
 * 成交额紧凑显示：1.28 万亿 / 856.32 亿 / 4,321.50 万，低于 1 万显示元。
 * 使用 BigInt 做整数四舍五入，不对原始金额做浮点运算。
 */
export function formatCompactAmount(value:string|number|null|undefined):string{
 if(value===null||value===undefined||value==='')return '—'
 const raw=typeof value==='number'?(Number.isFinite(value)?String(value):''):String(value)
 if(!/^-?\d+(\.\d+)?$/.test(raw))return '—'
 const negative=raw.startsWith('-'),unsigned=negative?raw.slice(1):raw
 const [whole,fraction='']=unsigned.split('.')
 const scaled=BigInt((whole||'0')+fraction.padEnd(6,'0').slice(0,6))
 const negativePrefix=negative&&scaled!==0n?'-':''
 const scales:[bigint,string][]=[
  [1000000000000n,'万亿'],
  [100000000n,'亿'],
  [10000n,'万'],
 ]
 for(const [base,label] of scales){
  if(scaled>=base*1000000n){
   // 保留两位小数：scaled 单位是 1e-6 元，换算成 base 后再乘 100 即除以 base*10000。
   const divisor=base*10000n
   let hundredths=scaled/divisor
   const remainder=scaled%divisor
   if(remainder*2n>=divisor)hundredths+=1n
   const digits=hundredths.toString().padStart(3,'0')
   return negativePrefix+groupInteger(digits.slice(0,-2))+'.'+digits.slice(-2)+' '+label
  }
 }
 // 1 万以下按元保留两位，整数部分加千分位。
	const yuan=formatDecimal(unsigned,2)
	const [yuanWhole,yuanFraction='00']=yuan.split('.')
	return negativePrefix+groupInteger(yuanWhole)+'.'+yuanFraction+' 元'
}