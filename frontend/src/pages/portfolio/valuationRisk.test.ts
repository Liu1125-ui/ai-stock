import {it,expect} from 'vitest'
import {evaluateRisk,maxDrawdown,pearson,risk} from './valuationRisk'
import type {DailyResponse} from '../../api/market'
import type {PortfolioMoneyLine} from '../../api/portfolioAnalyses'
const bars=Array.from({length:21},(_,i)=>({date:'2026-10-'+String(i+1).padStart(2,'0'),tradeStatus:1,close:String(i===20?110:100)}))
const quote={versionId:'v',priceDate:'2026-10-21',close:'110',status:'AVAILABLE'}
const line={instrumentId:'a',quote,quantity:'1'} as PortfolioMoneyLine
const data={instrumentId:'a',versionId:'v',bars,state:'AVAILABLE',missingTradingDates:[],priceBasis:'RAW'} as unknown as DailyResponse
it('uses frozen quantities, original quote versions and aligned closing dates',()=>{
 expect(risk([line],[data])).toBeCloseTo(2.17945)
 expect(risk([line],[{...data,versionId:'new'}])).toBeNull()
 expect(risk([line],[{...data,bars:data.bars.slice(1)}])).toBeNull()
 expect(risk([line],[{...data,bars:data.bars.slice().reverse()}])).toBeNull()
 const opposite={...data,bars:data.bars.map((b,i)=>({...b,close:i===20?'90':'100'}))}
 expect(risk([line,{...line,quote:{...line.quote,close:'90'}}],[data,opposite])).toBe(0)
})


it('computes fixed-quantity peak-to-trough drawdown and Pearson correlation with zero-variance guards',()=>{
 expect(maxDrawdown([100,110,99,120])).toBeCloseTo(10)
 expect(maxDrawdown([100,101,102])).toBe(0)
 expect(maxDrawdown([100])).toBeNull()
 expect(maxDrawdown([100,0])).toBeNull()
 expect(pearson([1,2,3,4],[2,4,6,8])).toBeCloseTo(1)
 expect(pearson([1,2,3,4],[8,6,4,2])).toBeCloseTo(-1)
 expect(pearson([1,1,1,1],[1,2,3,4])).toBeNull()
 expect(pearson([1,2],[1])).toBeNull()
})

it('evaluates volatility, drawdown and pairwise correlation together and withholds numbers on incomplete data',()=>{
 const secondBars=Array.from({length:21},(_,i)=>({date:'2026-10-'+String(i+1).padStart(2,'0'),tradeStatus:1,close:String(i%2===0?200:202)}))
 const secondLine={...line,instrumentId:'b',quote:{...line.quote,close:'200'}} as PortfolioMoneyLine
 const secondData={...data,instrumentId:'b',bars:secondBars} as unknown as DailyResponse
 const ok=evaluateRisk([line,secondLine],[data,secondData])
 expect(ok.state).toBe('AVAILABLE')
 expect(ok.volatilityPercent).not.toBeNull()
 expect(ok.maxDrawdownPercent).not.toBeNull()
 expect(ok.maxDrawdownPercent!).toBeGreaterThanOrEqual(0)
 expect(ok.correlationState).toBe('AVAILABLE')
 expect(ok.pairs).toHaveLength(1)
 expect(ok.pairs[0]).toMatchObject({a:'a',b:'b'})
 expect(ok.averageCorrelation).toBe(ok.pairs[0]!.value)
 expect(ok.industryRisk.state).toBe('UNAVAILABLE')
 expect(ok.industryRisk.reason).toContain('资产估值与分析')
 expect(ok.industryRisk.reason).not.toContain('暂缓')
 expect(ok.notes.some(note=>note.includes('样本较短'))).toBe(true)

 const single=evaluateRisk([line],[data])
 expect(single.state).toBe('AVAILABLE')
 expect(single.correlationState).toBe('NOT_APPLICABLE')
 expect(single.averageCorrelation).toBeNull()

 const incomplete=evaluateRisk([line,secondLine],[data,{...secondData,bars:secondBars.slice(1)} as unknown as DailyResponse])
 expect(incomplete.state).toBe('INSUFFICIENT')
 expect(incomplete.volatilityPercent).toBeNull()
 expect(incomplete.maxDrawdownPercent).toBeNull()
 expect(incomplete.averageCorrelation).toBeNull()
 expect(incomplete.reasons.some(reason=>reason.includes('b'))).toBe(true)

 const flatQuote={...line.quote,close:'100'}
 const flatLine={...line,quote:flatQuote} as PortfolioMoneyLine
 const flatSecond={...secondLine,quote:{...secondLine.quote,close:'100'}} as PortfolioMoneyLine
 const flatA={...data,bars:data.bars.map(b=>({...b,close:'100'}))} as unknown as DailyResponse
 const flatB={...secondData,bars:secondData.bars.map(b=>({...b,close:'100'}))} as unknown as DailyResponse
 const flat=evaluateRisk([flatLine,flatSecond],[flatA,flatB])
 expect(flat.state).toBe('AVAILABLE')
 expect(flat.correlationState).toBe('INSUFFICIENT')
 expect(flat.pairs[0]!.value).toBeNull()
 expect(flat.averageCorrelation).toBeNull()
})
