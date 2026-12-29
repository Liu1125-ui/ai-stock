import {it,expect} from 'vitest'
import {
 classifyPredictionLink,
 errorComparison,
 groupLedgerBreakdown,
 groupPnl,
 linkedGroups,
 matchesStockQuery,
 matchesVerificationFilter,
 rankCandidatePredictions,
 recordFormError,
 shanghaiDate,
 timingFlags,
 timingLabel,
 tradeHoldingWindow,
 unlinkedTrades,
 verificationCounts,
} from './predictionReview'
import type {Trade} from './userTools'

const linked=(over:Partial<Trade>={}):Trade=>({id:'SH600030',date:'2026-12-16',qty:100,price:1010,fee:500,note:'',seq:1,voided:false,
 prediction:{predictionId:'p1',originDate:'2026-12-15',modelVersionId:'m1',reason:'看好后市',recordedAt:'2026-12-16T02:00:00Z'},...over})

it('groups active linked trades by prediction id and skips voided or unlinked rows',()=>{
 const rows=[
  linked({seq:1}),
  linked({seq:2,date:'2026-12-17',qty:-100,price:1100,prediction:{predictionId:'p1',originDate:'2026-12-15',modelVersionId:'m1',reason:'看好后市',recordedAt:'2026-12-16T02:00:00Z'}}),
  linked({seq:3,voided:true}),
  {id:'SH600004',date:'2026-12-16',qty:100,price:1000,fee:0,seq:4},
  linked({seq:5,id:'SH600004',date:'2026-12-18',prediction:{predictionId:'p2',originDate:'2026-12-17',modelVersionId:'m2',reason:'第二条',recordedAt:'2026-12-18T01:00:00Z'}}),
 ]
 const groups=linkedGroups(rows)
 expect(groups.map(g=>g.predictionId)).toEqual(['p2','p1'])
 expect(groups[1]!.trades).toHaveLength(2)
 expect(groups[1]!.originDate).toBe('2026-12-15')
 expect(groups[1]!.stock).toBe('SH600030')
})

it('compares model and baseline errors only on the same verified dates with both values',()=>{
 const result=errorComparison([
  {state:'VERIFIED',normalizedAbsoluteError:'0.01',baselineNormalizedAbsoluteError:'0.10'},
  {state:'VERIFIED',normalizedAbsoluteError:'0.03',baselineNormalizedAbsoluteError:'0.20'},
  {state:'VERIFIED',normalizedAbsoluteError:'0.04'},
  {state:'MISSING',normalizedAbsoluteError:'0.01',baselineNormalizedAbsoluteError:'0.10'},
  {state:'VERIFIED',normalizedAbsoluteError:null,baselineNormalizedAbsoluteError:'0.50'},
 ])
 expect(result.count).toBe(2)
 expect(result.modelPercent).toBeCloseTo(2)
 expect(result.baselinePercent).toBeCloseTo(15)
 expect(errorComparison([])).toEqual({count:0,modelPercent:null,baselinePercent:null})
})

it('computes simulation pnl from net shares and latest verified close including fees',()=>{
 const buy=linked()
 const pnl=groupPnl([buy],[
  {state:'VERIFIED',targetDate:'2026-12-16',actualPrice:'10.50'},
  {state:'VERIFIED',targetDate:'2026-12-17',actualPrice:'10.80'},
  {state:'WAITING',targetDate:'2026-12-18',actualPrice:'99.00'},
 ])
 // 100*1080 - (100*1010+500) = 6500 分 = 65.00 元
 expect(pnl).toMatchObject({qty:100,netCashFen:-101500,latestActualFen:1080,latestDate:'2026-12-17',pnlFen:6500})
 const none=groupPnl([buy],[{state:'WAITING',targetDate:'2026-12-16'}])
 expect(none.pnlFen).toBeNull()
 const closed=groupPnl([buy,linked({seq:2,date:'2026-12-17',qty:-100,price:1080,fee:500})],[])
 expect(closed.qty).toBe(0)
 expect(closed.pnlFen).toBeNull()
})

it('marks backfilled trades and after-due links from server timestamps in Shanghai time',()=>{
 expect(shanghaiDate('2026-12-15T16:30:00Z')).toBe('2026-12-16')
 const sameDay=timingFlags('2026-12-16T02:00:00Z',['2026-12-16'],'2026-12-16')
 expect(sameDay).toEqual({recordedDate:'2026-12-16',backfilledTrade:false,afterDue:false})
 expect(timingLabel(sameDay)).toContain('事前关联')
 const backfill=timingFlags('2026-12-18T02:00:00Z',['2026-12-16'],'2026-12-16')
 expect(backfill.backfilledTrade).toBe(true)
 expect(backfill.afterDue).toBe(true)
 expect(timingLabel(backfill)).toContain('不构成事前预测决策')
 const beforeDue=timingFlags('2026-12-18T02:00:00Z',['2026-12-18'],'2026-12-18')
 expect(beforeDue.backfilledTrade).toBe(false)
 expect(beforeDue.afterDue).toBe(false)
 expect(timingFlags(null,[],null)).toEqual({recordedDate:null,backfilledTrade:false,afterDue:false})
})

it('validates the record-trade form before any request',()=>{
 const form={date:'2026-12-16',qty:'100',price:'10.10',fee:'5.00',reason:'看好后市',note:''}
 expect(recordFormError(form,1,'2026-12-16')).toBeNull()
 expect(recordFormError({...form,qty:'150'},1,'2026-12-16')).toContain('100 股整数倍')
 expect(recordFormError({...form,qty:'150'},-1,'2026-12-16')).toBeNull()
 expect(recordFormError({...form,date:'2026-12-17'},1,'2026-12-16')).toContain('不能晚于今天')
 expect(recordFormError({...form,price:'0'},1,'2026-12-16')).toContain('成交价')
 expect(recordFormError({...form,fee:'-1'},1,'2026-12-16')).toContain('费用')
 expect(recordFormError({...form,reason:'   '},1,'2026-12-16')).toContain('个人理由')
 expect(recordFormError({...form,reason:'看'.repeat(201)},1,'2026-12-16')).toContain('200')
 expect(recordFormError({...form,note:'备'.repeat(201)},1,'2026-12-16')).toContain('备注')
})

it('extracts active unlinked trades sorted newest first and classifies candidate links',()=>{
 const rows:Trade[]=[
  {seq:1,id:'SH600030',date:'2026-12-15',qty:100,price:1000,fee:500,voided:false},
  {seq:2,id:'SH600030',date:'2026-12-17',qty:-100,price:1050,fee:500,voided:false,tradeSource:'ORDER',orderCreatedAt:'2026-12-17T02:00:00Z'},
  {seq:3,id:'SH600030',date:'2026-12-18',qty:100,price:1060,fee:500,voided:true},
  linked({seq:4}),
 ]
 expect(unlinkedTrades(rows).map(r=>r.seq)).toEqual([2,1])
 expect(classifyPredictionLink({date:'2026-12-17',orderCreatedAt:'2026-12-17T02:00:00Z'},{createdAt:'2026-12-17T01:00:00Z',originDate:'2026-12-16'})).toBe('BASIS')
 expect(classifyPredictionLink({date:'2026-12-17',orderCreatedAt:'2026-12-17T02:00:00Z'},{createdAt:'2026-12-17T03:00:00Z',originDate:'2026-12-16'})).toBe('POST_HOC')
 expect(classifyPredictionLink({date:'2026-12-16'},{createdAt:'2026-12-16T01:00:00Z',originDate:'2026-12-15'})).toBe('UNCERTAIN')
 const ranked=rankCandidatePredictions({date:'2026-12-16'},[
  {predictionId:'late',createdAt:'2026-12-18T01:00:00Z',originDate:'2026-12-17'},
  {predictionId:'same',createdAt:'2026-12-16T01:00:00Z',originDate:'2026-12-15'},
  {predictionId:'early-old',createdAt:'2026-12-14T01:00:00Z',originDate:'2026-12-13'},
  {predictionId:'early-new',createdAt:'2026-12-15T10:00:00Z',originDate:'2026-12-15'},
 ])
 expect(ranked.map(r=>r.item.predictionId)).toEqual(['early-new','early-old','same','late'])
 expect(ranked.map(r=>r.kind)).toEqual(['BASIS','BASIS','UNCERTAIN','POST_HOC'])
})

it('separates verification states, computes holding window and ledger-consistent breakdown, and filters accurately',()=>{
 const pts=[
  {state:'VERIFIED',targetDate:'2026-12-16',actualPrice:'10.50'},
  {state:'VERIFIED',targetDate:'2026-12-17',actualPrice:'10.80'},
  {state:'WAITING',targetDate:'2026-12-18'},
  {state:'MISSING',targetDate:'2026-12-19'},
  {state:'SUSPENDED',targetDate:'2026-12-22'},
 ]
 const counts=verificationCounts(pts)
 expect(counts).toEqual({verified:2,waiting:1,failed:1,suspended:1,total:5})
 expect(matchesVerificationFilter(counts,'partial')).toBe(true)
 expect(matchesVerificationFilter(counts,'issue')).toBe(true)
 expect(matchesVerificationFilter(counts,'complete')).toBe(false)
 expect(matchesStockQuery('SH600030','中信证券','中信')).toBe(true)
 expect(matchesStockQuery('SH600030','中信证券','茅台')).toBe(false)

 const buy={seq:1,id:'SH600030',date:'2026-12-16',qty:100,price:1000,fee:500,voided:false}
 const sell={seq:2,id:'SH600030',date:'2026-12-17',qty:-100,price:1080,fee:500,voided:false}
 const win=tradeHoldingWindow([buy,sell],pts)
 expect(win).toMatchObject({startDate:'2026-12-16',endDate:'2026-12-17',isHolding:false,heldDays:2})

 // 仅关联卖出流水时仍使用完整账本买入成本计算已实现盈亏：108000 - 100500 - 500 = +7000 分
 const bd=groupLedgerBreakdown([sell],[buy,sell],pts)
 expect(bd.status).toBe('CLOSED')
 expect(bd.realizedPnlFen).toBe(7000)
 expect(bd.usesPriorLedgerCost).toBe(true)
})
