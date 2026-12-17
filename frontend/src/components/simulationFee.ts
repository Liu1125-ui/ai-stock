import {parseYuanToCents} from './simulationReview'

export interface FeeRates{
 commissionWan:string
 minimumYuan:string
 stampWan:string
 transferWan:string
}

export interface FeeResult{
 feeFen:number
 commissionFen:number
 stampFen:number
 transferFen:number
}

function parseRateWan(value:string){
 const text=value.trim()
 if(!/^\d{1,4}(\.\d{1,4})?$/.test(text))throw Error('费率须为非负数，最多四位小数。')
 const [whole,frac='']=text.split('.')
 return BigInt(whole)*10000n+BigInt((frac+'0000').slice(0,4))
}

function roundRate(amountFen:number,rate:bigint){
 // rate 的单位是万分之一；rate*1e4 后按 1e8 分母四舍五入到分。
 return Number((BigInt(amountFen)*rate+50000000n)/100000000n)
}

export function calculateFee(side:1|-1,qty:number,priceFen:number,rates:FeeRates):FeeResult{
 if(!Number.isSafeInteger(qty)||qty<=0)throw Error('股数须为正整数。')
 if(!Number.isSafeInteger(priceFen)||priceFen<=0)throw Error('成交价须为正数。')
 const minimumFen=parseYuanToCents(rates.minimumYuan)
 if(minimumFen==null||minimumFen<0)throw Error('最低佣金须为非负金额，最多两位小数。')
 const commissionRate=parseRateWan(rates.commissionWan)
 const stampRate=parseRateWan(rates.stampWan)
 const transferRate=parseRateWan(rates.transferWan)
 const amount=Number(BigInt(qty)*BigInt(priceFen))
 if(!Number.isSafeInteger(amount))throw Error('成交金额过大，无法辅助计算费用。')
 const commissionFen=Math.max(roundRate(amount,commissionRate),minimumFen)
 const stampFen=side<0?roundRate(amount,stampRate):0
 const transferFen=roundRate(amount,transferRate)
 const feeFen=commissionFen+stampFen+transferFen
 if(!Number.isSafeInteger(feeFen))throw Error('费用金额过大。')
 return {feeFen,commissionFen,stampFen,transferFen}
}
