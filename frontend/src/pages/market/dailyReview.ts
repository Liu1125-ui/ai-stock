import type {DailyPoint} from '../../api/market'

export function dailyReview(bars:readonly DailyPoint[]){
  const traded=bars.filter(b=>b.tradeStatus===1)
  const last=traded.at(-1)
  if(!last)return null
  const volumes=traded.slice(-6).map(b=>b.volumeShares==null?NaN:Number(b.volumeShares))
  const sum=volumes.slice(0,5).reduce((a,b)=>a+b,0)
  const volume=volumes.length===6&&volumes.every(v=>Number.isFinite(v)&&v>=0)&&sum>0?volumes[5]!*5/sum:null
  function volatility(n:number){
    const close=traded.slice(-n-1).map(b=>Number(b.close))
    if(close.length!==n+1||close.some(c=>!Number.isFinite(c)||c<=0))return null
    const changes=close.slice(1).map((c,i)=>c/close[i]!-1)
    const mean=changes.reduce((s,c)=>s+c,0)/n
    return Math.sqrt(changes.reduce((s,c)=>s+(c-mean)**2,0)/n)*100
  }
  const ranges=[20,60].map(n=>{
    const rows=traded.slice(-n)
    if(rows.length<n||rows.some(b=>!(Number(b.low)>0&&Number(b.high)>=Number(b.low)&&Number.isFinite(Number(b.high)))))return null
    const low=Math.min(...rows.map(b=>Number(b.low))),high=Math.max(...rows.map(b=>Number(b.high)))
    const close=Number(last!.close)
    if(!(close>=low&&close<=high))return null
    return {n,low,high,position:high>low?(close-low)*100/(high-low):null}
  })
  return {last,volume,ranges,short:volatility(20),long:volatility(60)}
}
