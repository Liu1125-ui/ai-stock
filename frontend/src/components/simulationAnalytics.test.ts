import {expect,it} from 'vitest'
import {benchmarkComparison,buildSimulationAnalytics,closedPositionRecords,equityAnalytics,sellPnlBySeq,sellStats} from './simulationAnalytics'
import type {SimulationMarketHistory} from '../api/simulation'

const buy={date:'2026-12-01',id:'SH600030',qty:100,price:1000,fee:500,seq:1,voided:false}
const buy0={...buy,fee:0}
function history(over:Partial<SimulationMarketHistory>={}):SimulationMarketHistory{
 return {
  from:'2026-12-01',to:'2026-12-03',
  stocks:{
   SH600030:{state:'AVAILABLE',points:[
    {date:'2026-12-01',close:'10.00',tradeStatus:1},
    {date:'2026-12-02',close:'11.00',tradeStatus:1},
    {date:'2026-12-03',close:'12.00',tradeStatus:1},
   ]},
  },
  benchmark:{indexId:'CSI_300',state:'AVAILABLE',source:'expanded_daily',points:[
   {date:'2026-12-01',close:'4000'},{date:'2026-12-02',close:'4040'},{date:'2026-12-03',close:'3960'},
  ]},
  warnings:[],
  ...over,
 }
}

it('computes sell-event win rate, profit/loss ratio and FIFO holding days',()=>{
 const rows=[
  {...buy},
  {date:'2026-12-03',id:'SH600030',qty:-40,price:1100,fee:200,seq:2,voided:false},
  {date:'2026-12-05',id:'SH600030',qty:-60,price:900,fee:0,seq:3,voided:false},
  {date:'2026-12-06',id:'SH600004',qty:100,price:1000,fee:0,seq:4,voided:false},
  {date:'2026-12-07',id:'SH600004',qty:-100,price:1000,fee:0,seq:5,voided:false},
 ]
 const stats=sellStats(rows)
 expect(stats.sellEvents).toBe(3)
 expect(stats.wins).toBe(1)
 expect(stats.losses).toBe(1)
 expect(stats.flat).toBe(1)
 expect(stats.winRatePercent).toBeCloseTo(33.333,2)
 expect(stats.profitLossRatio).toBeCloseTo(3600/6300,6)
 expect(stats.averageHoldingDays).toBeCloseTo(2.1,6)
 expect(sellStats([...rows,{...rows[0],seq:9,voided:true}]).sellEvents).toBe(3)
})

it('builds an equity curve from effective trades and RAW closes with drawdown and benchmark',()=>{
 const equity=equityAnalytics([buy0],200000,history())!
 expect(equity.points.map(p=>p.equityFen)).toEqual([200000,210000,220000])
 expect(equity.startDate).toBe('2026-12-01'); expect(equity.endDate).toBe('2026-12-03')
 expect(equity.maxDrawdownPercent).toBe(0); expect(equity.periodReturnPercent).toBeCloseTo(10,6)
 expect(equity.totalReturnPercent).toBeCloseTo(10,6); expect(equity.skippedDates).toBe(0)
 const benchmark=benchmarkComparison([buy0],equity,history())
 expect(benchmark.source).toBe('CSI_300'); expect(benchmark.benchmarkReturnPercent).toBeCloseTo(-1,6)
 expect(benchmark.excessPercent).toBeCloseTo(11,6)
 const analytics=buildSimulationAnalytics([buy0],200000,history())
 expect(analytics.tradeStats.sellEvents).toBe(0)
 expect(analytics.benchmark.source).toBe('CSI_300')
})

it('skips dates where a held stock lacks a valid close and computes drawdown over available points',()=>{
 const h=history({benchmark:{indexId:'CSI_300',state:'EMPTY',source:'expanded_daily',points:[]},stocks:{
  SH600030:{state:'AVAILABLE',points:[
   {date:'2026-12-01',close:'10.00',tradeStatus:1},
   {date:'2026-12-03',close:'8.00',tradeStatus:1},
  ]},
  SH600004:{state:'AVAILABLE',points:[{date:'2026-12-02',close:'5.00',tradeStatus:1}]},
 }})
 const equity=equityAnalytics([buy0],200000,h)!
 expect(equity.points.map(p=>p.date)).toEqual(['2026-12-01','2026-12-03'])
 expect(equity.skippedDates).toBe(1)
 expect(equity.maxDrawdownPercent).toBeCloseTo(10,6)
 expect(equity.periodReturnPercent).toBeCloseTo(-10,6)
 const benchmark=benchmarkComparison([buy0],equity,h)
 expect(benchmark.source).toBe('SAME_STOCK_BUY_AND_HOLD')
 expect(benchmark.benchmarkReturnPercent).toBeCloseTo(-20,6)
})

it('falls back to equal-weight same-stock buy-and-hold when CSI300 does not cover the period',()=>{
 const h=history({
  benchmark:{indexId:'CSI_300',state:'EMPTY',source:'expanded_daily',points:[]},
  stocks:{
   SH600030:{state:'AVAILABLE',points:[
    {date:'2026-12-01',close:'10.00',tradeStatus:1},
    {date:'2026-12-03',close:'12.00',tradeStatus:1},
   ]},
   SH600004:{state:'AVAILABLE',points:[
    {date:'2026-12-01',close:'5.00',tradeStatus:1},
    {date:'2026-12-03',close:'5.50',tradeStatus:1},
   ]},
  },
 })
 const rows=[buy,{date:'2026-12-01',id:'SH600004',qty:100,price:500,fee:0,seq:2,voided:false}]
 const equity=equityAnalytics(rows,200000,h)!
 const benchmark=benchmarkComparison(rows,equity,h)
 expect(benchmark.source).toBe('SAME_STOCK_BUY_AND_HOLD')
 expect(benchmark.benchmarkReturnPercent).toBeCloseTo(((12/10-1)*100+(5.5/5-1)*100)/2,6)
 expect(benchmark.reason).toContain('降级')
})

it('reports unavailable analytics when initial cash or market history is missing',()=>{
 const noCash=buildSimulationAnalytics([buy],null,history())
 expect(noCash.tradeStats.sellEvents).toBe(0)
 expect(noCash.equity).toBeNull(); expect(noCash.benchmark.source).toBe('UNAVAILABLE')
 expect(noCash.benchmark.reason).toContain('未设置初始资金')
 const noHistory=buildSimulationAnalytics([buy],200000,null)
 expect(noHistory.equity).toBeNull(); expect(noHistory.benchmark.source).toBe('UNAVAILABLE')
 expect(noHistory.tradeStats.sellEvents).toBe(0)
 const emptyCurve=equityAnalytics([buy],200000,history({stocks:{SH600030:{state:'UNAVAILABLE',points:[]}}}))
 expect(emptyCurve).toBeNull()
})

it('computes max win/loss, sellPnlBySeq and closed position cycle records accurately',()=>{
 const rows=[
  {date:'2026-12-01',id:'SH600030',qty:100,price:1000,fee:500,seq:1,voided:false},
  {date:'2026-12-03',id:'SH600030',qty:-40,price:1100,fee:200,seq:2,voided:false},
  {date:'2026-12-05',id:'SH600030',qty:-60,price:900,fee:300,seq:3,voided:false},
 ]
 const stats=sellStats(rows)
 expect(stats.maxWinFen).toBe(3600)
 expect(stats.maxLossFen).toBe(-6600)
 const pnlMap=sellPnlBySeq(rows)
 expect(pnlMap.get(2)).toBe(3600)
 expect(pnlMap.get(3)).toBe(-6600)
 const cycles=closedPositionRecords(rows)
 expect(cycles).toHaveLength(1)
 expect(cycles[0]).toMatchObject({
  id:'SH600030',buyDate:'2026-12-01',sellDate:'2026-12-05',holdingDays:4,totalQty:100,
  buyCostFen:100500,sellAmountFen:98000,totalFeeFen:1000,realizedPnlFen:-3000,
 })
})
