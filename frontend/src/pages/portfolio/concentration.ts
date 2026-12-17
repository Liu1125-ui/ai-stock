import type {PortfolioAnalysis} from '../../api/portfolioAnalyses'

export function concentration(data:PortfolioAnalysis){
  if(data.state!=='COMPLETE'||data.mixedDates||!data.lines.length||
    data.positionCount!==data.lines.length||data.valuedCount!==data.lines.length)return null
  const sorted=data.lines.map(line=>({stock:line.instrumentId,value:Math.round(Number(line.marketValue)*100)}))
    .sort((a,b)=>b.value-a.value)
  if(sorted.some(x=>!Number.isSafeInteger(x.value)||x.value<=0))return null
  const total=sorted.reduce((s,x)=>s+x.value,0)
  if(!Number.isSafeInteger(total))return null
  return {first:sorted[0]!.stock,largest:100*sorted[0]!.value/total,top:100*sorted.slice(0,3).reduce((s,x)=>s+x.value,0)/total}
}
