import {it,expect} from 'vitest'
import {cashAfter,nextOpen,parseYuanToCents,quotePriceToCents,simulationCsv,simulationOverview,tradeRuleError} from './simulationReview'
import type {DailyResponse,Summary} from '../api/market'
const buy={id:'SH600030',date:'2026-12-01',price:1000,qty:10,fee:5}
it('includes both fees and detects historical overdraft',()=>{
 expect(cashAfter(10005,[buy,{...buy,qty:-10}])).toEqual({balance:9995,overdrawn:false})
 expect(cashAfter(10000,[buy,{...buy,qty:-10}]).overdrawn).toBe(true)
})
it('ignores the signal day and suspension, rejects gaps and locked bars',()=>{
 const data={state:'AVAILABLE',priceBasis:'RAW',missingTradingDates:[],bars:[1,2,3].map(i=>({date:'2026-12-0'+i,tradeStatus:i===2?0:1,open:'10.00',high:'11',low:'9'}))} as unknown as DailyResponse
 expect(nextOpen(data,buy.date)?.date).toBe('2026-12-03')
 expect(nextOpen({...data,bars:data.bars.map(b=>({...b,open:'10.500000'}))},buy.date)?.open).toBe('10.50')
 expect(nextOpen({...data,missingTradingDates:['2026-12-02']},buy.date)).toBeNull()
 expect(nextOpen({...data,bars:data.bars.map(b=>({...b,high:b.low}))},buy.date)).toBeNull()
})
function quote(close:string,date='2026-12-02',freshness:Summary['freshness']='FRESH'):Summary{
 return {instrumentId:'SH600030',state:'AVAILABLE',versionId:'v1',provider:'test',priceBasis:'RAW',lastTradeDate:date,close,freshness,lastUpdateError:null} as Summary
}
it('parses yuan inputs and six-decimal quote prices without binary-float money',()=>{
 expect(parseYuanToCents('10')).toBe(1000)
 expect(parseYuanToCents('10.5')).toBe(1050)
 expect(parseYuanToCents('10.05')).toBe(1005)
 expect(parseYuanToCents('1000000000.00')).toBe(100000000000)
 expect(parseYuanToCents('0')).toBe(0)
 expect(parseYuanToCents('1.234')).toBeNull()
 expect(parseYuanToCents('-1')).toBeNull()
 expect(parseYuanToCents('1234567890123')).toBeNull()
 expect(quotePriceToCents('10.005')).toBe(1001)
 expect(quotePriceToCents('10.004999')).toBe(1000)
 expect(quotePriceToCents('16.158194')).toBe(1616)
 expect(quotePriceToCents('10.1234567')).toBeNull()
})
it('computes cash, total assets, fees, return and allocation when a quote is available',()=>{
 const result=simulationOverview([{id:'SH600030',date:'2026-12-01',price:1000,qty:100,fee:500}],200000,{SH600030:quote('11.00')})
 expect(result.cashFen).toBe(99500)
 expect(result.marketValueFen).toBe(110000)
 expect(result.totalAssetsFen).toBe(209500)
 expect(result.realizedFen).toBe(0)
 expect(result.floatingFen).toBe(9500)
 expect(result.totalPnlFen).toBe(9500)
 expect(result.totalReturnPercent).toBeCloseTo(4.75,8)
 expect(result.totalFeesFen).toBe(500)
 expect(result.totalBuyFen).toBe(100500)
 expect(result.totalSellFen).toBe(0)
 expect(result.netInvestedFen).toBe(100500)
 expect(result.holdings[0]).toMatchObject({qty:100,cost:100500,closeFen:1100,marketValueFen:110000,floatingFen:9500,allocationPercent:100,quoteDate:'2026-12-02'})
 expect(result.valuationComplete).toBe(true)
})
it('marks valuation incomplete when a holding lacks a quote without inventing zero market value',()=>{
 const rows=[{id:'SH600030',date:'2026-12-01',price:1000,qty:100,fee:500},{id:'SH600004',date:'2026-12-02',price:2000,qty:100,fee:0}]
 const result=simulationOverview(rows,500000,{SH600030:quote('11.00')})
 expect(result.cashFen).toBe(199500)
 expect(result.marketValueFen).toBeNull()
 expect(result.floatingFen).toBeNull()
 expect(result.totalPnlFen).toBeNull()
 expect(result.totalAssetsFen).toBeNull()
 expect(result.totalReturnPercent).toBeNull()
 expect(result.valuationComplete).toBe(false)
 expect(result.holdings.find(h=>h.id==='SH600004')).toMatchObject({closeFen:null,marketValueFen:null,floatingFen:null})
})
it('tracks partial and full sells and keeps closed realized profit in the total',()=>{
 const buyRow={id:'SH600030',date:'2026-12-01',price:1000,qty:100,fee:500}
 const partial=simulationOverview([buyRow,{...buyRow,date:'2026-12-02',qty:-40,price:1100,fee:200}],200000,{SH600030:quote('11.00')})
 expect(partial.realizedFen).toBe(3600)
 expect(partial.floatingFen).toBe(5700)
 expect(partial.totalPnlFen).toBe(9300)
 expect(partial.cashFen).toBe(143300)
 expect(partial.totalAssetsFen).toBe(209300)
 expect(partial.holdings[0]).toMatchObject({qty:60,cost:60300,marketValueFen:66000,floatingFen:5700,allocationPercent:100})
 const closed=simulationOverview([buyRow,{...buyRow,date:'2026-12-02',qty:-100,price:1100,fee:500}],200000,{})
 expect(closed.hasHoldings).toBe(false)
 expect(closed.holdings).toEqual([])
 expect(closed.closed).toEqual([{id:'SH600030',realized:9000}])
 expect(closed.realizedFen).toBe(9000)
 expect(closed.marketValueFen).toBe(0)
 expect(closed.totalPnlFen).toBe(9000)
 expect(closed.cashFen).toBe(209000)
 expect(closed.totalAssetsFen).toBe(209000)
 expect(closed.totalReturnPercent).toBeCloseTo(4.5,8)
 expect(closed.valuationComplete).toBe(true)
})
it('keeps P&L available without initial cash but leaves cash, assets and return unavailable',()=>{
 const rows=[{id:'SH600030',date:'2026-12-01',price:1000,qty:100,fee:500}]
 const result=simulationOverview(rows,null,{SH600030:quote('11.00')})
 expect(result.initialCashFen).toBeNull()
 expect(result.cashFen).toBeNull()
 expect(result.totalAssetsFen).toBeNull()
 expect(result.totalReturnPercent).toBeNull()
 expect(result.marketValueFen).toBe(110000)
 expect(result.floatingFen).toBe(9500)
 expect(result.totalPnlFen).toBe(9500)
 expect(result.holdings[0]!.allocationPercent).toBe(100)
})
it('does not use unavailable quotes and preserves stale quote dates/freshness',()=>{
 const rows=[{id:'SH600030',date:'2026-12-01',price:1000,qty:100,fee:500}]
 const unavailable=simulationOverview(rows,200000,{SH600030:{...quote('11.00'),state:'UNAVAILABLE',freshness:'UNKNOWN'}})
 expect(unavailable.valuationComplete).toBe(false)
 expect(unavailable.holdings[0]!.closeFen).toBeNull()
 const stale=simulationOverview(rows,200000,{SH600030:quote('11.00','2026-11-28','STALE')})
 expect(stale.holdings[0]).toMatchObject({quoteDate:'2026-11-28',quoteFreshness:'STALE'})
 expect(stale.totalAssetsFen).toBe(209500)
})
it('ignores voided rows in totals and exports only effective rows with escaped notes',()=>{
 const active={id:'SH600030',date:'2026-12-01',price:1000,qty:100,fee:500,note:'突破,买入 "A"',seq:1,voided:false}
 const voided={...active,seq:2,qty:100,price:1100,fee:0,voided:true}
 const result=simulationOverview([active,voided],200000,{SH600030:quote('11.00')})
 expect(result.cashFen).toBe(99500)
 expect(result.totalBuyFen).toBe(100500)
 expect(result.realizedFen).toBe(0)
 expect(result.holdings[0]).toMatchObject({qty:100,cost:100500})
 expect(simulationCsv([active,voided])).toBe('日期,股票,股数(负数为卖出),成交价(元),费用(元),备注\r\n2026-12-01,SH600030,100,10.00,5.00,"突破,买入 ""A"""')
 expect(simulationCsv([{...active,voided:true}])).toBe('日期,股票,股数(负数为卖出),成交价(元),费用(元),备注')
})
it('prechecks 100-share lots and T+1 sellable quantities while ignoring voided rows',()=>{
 const buy={id:'SH600030',date:'2026-12-01',qty:100,price:1000,fee:0,seq:1,voided:false}
 expect(tradeRuleError([],{...buy,qty:150})).toContain('100 股整数倍')
 expect(tradeRuleError([],{...buy,qty:100})).toBeNull()
 expect(tradeRuleError([buy],{...buy,date:'2026-12-01',qty:-100})).toContain('T+1')
 expect(tradeRuleError([buy],{...buy,date:'2026-12-02',qty:-100})).toBeNull()
 expect(tradeRuleError([buy],{...buy,date:'2026-12-02',qty:-150})).toContain('T+1')
 const secondBuy={...buy,seq:2,date:'2026-12-02'}
 expect(tradeRuleError([buy,secondBuy],{...buy,seq:3,date:'2026-12-02',qty:-100})).toBeNull()
 expect(tradeRuleError([buy,secondBuy],{...buy,seq:3,date:'2026-12-02',qty:-200})).toContain('T+1')
 expect(tradeRuleError([{...buy,voided:true}],{...buy,date:'2026-12-01',qty:-100})).toContain('T+1')
})
it('reduces sellable shares by pending sell orders after T+1 check',()=>{
 const buy={id:'SH600030',date:'2026-12-01',qty:100,price:1000,fee:0,seq:1,voided:false}
 const sell={...buy,seq:2,date:'2026-12-02',qty:-100}
 const frozen=tradeRuleError([buy],sell,100)
 expect(frozen).toContain('卖出超过未冻结可卖数量')
 expect(frozen).toContain('已冻结 100 股')
 expect(frozen).toContain('本次可卖 0 股')
 expect(tradeRuleError([buy],{...sell,qty:-50},100)).toContain('卖出超过未冻结可卖数量')
 expect(tradeRuleError([buy],{...sell,qty:-40},50)).toBeNull()
 expect(tradeRuleError([buy],sell,0)).toBeNull()
})
it('deducts frozen buy cash from available cash and includes it once in total assets',()=>{
 const rows=[{id:'SH600030',date:'2026-12-01',price:1000,qty:100,fee:500}]
 const result=simulationOverview(rows,200000,{SH600030:quote('11.00')},10050)
 expect(result.frozenCashFen).toBe(10050)
 expect(result.cashFen).toBe(89450)
 expect(result.totalAssetsFen).toBe(209500)
 expect(result.totalPnlFen).toBe(9500)
 expect(result.totalReturnPercent).toBeCloseTo(4.75,8)
 const noCash=simulationOverview(rows,null,{SH600030:quote('11.00')},10050)
 expect(noCash.frozenCashFen).toBe(10050)
 expect(noCash.cashFen).toBeNull()
 expect(noCash.totalAssetsFen).toBeNull()
 expect(noCash.totalReturnPercent).toBeNull()
})
