import {describe,expect,it} from 'vitest'
import {
  calcAverageDownByLots,calcAverageDownByTarget,calcBreakevenAndStops,
  calcIntradayT,evaluatePositionWarnings,formatBpsPercent,formatFenYuan,
} from './positionCalculator'

describe('positionCalculator zero-float math',()=>{
  it('calculates average down by lots including buy fee',()=>{
    const r=calcAverageDownByLots({heldQty:1000,costFen:2000,buyPriceFen:1600,addLots:5})
    expect(r.ok).toBe(true)
    expect(r.addQty).toBe(500)
    expect(r.addAmountFen).toBe(800000)
    expect(r.addFeeFen).toBeGreaterThanOrEqual(500) // min 5 yuan commission
    expect(r.newTotalQty).toBe(1500)
    expect(r.newAvgCostFen).toBeGreaterThan(1866)
    expect(r.breakevenRiseBps).toBeGreaterThan(0n)
  })

  it('binary-searches minimum whole lots for target average cost and rejects impossible targets',()=>{
    const ok=calcAverageDownByTarget({heldQty:1000,costFen:2000,buyPriceFen:1600,targetCostFen:1800})
    expect(ok.ok).toBe(true)
    expect(ok.newAvgCostFen).toBeLessThanOrEqual(1800)
    const prev=calcAverageDownByLots({heldQty:1000,costFen:2000,buyPriceFen:1600,addLots:ok.addLots-1})
    expect(prev.newAvgCostFen).toBeGreaterThan(1800)

    expect(calcAverageDownByTarget({heldQty:1000,costFen:2000,buyPriceFen:2000,targetCostFen:1800}).ok).toBe(false)
    expect(calcAverageDownByTarget({heldQty:1000,costFen:2000,buyPriceFen:1600,targetCostFen:1600}).ok).toBe(false)
    expect(calcAverageDownByTarget({heldQty:1000,costFen:2000,buyPriceFen:1600,targetCostFen:2100}).ok).toBe(false)
  })

  it('calculates intraday T net profit and breakeven spread',()=>{
    const r=calcIntradayT({qty:1000,sellPriceFen:1850,buyPriceFen:1790})
    expect(r.ok).toBe(true)
    expect(r.grossDiffFen).toBe(60000)
    expect(r.sellFeeFen).toBeGreaterThan(r.buyFeeFen) // stamp duty on sell
    expect(r.netProfitFen).toBe(r.grossDiffFen-r.totalFeeFen)
    expect(r.breakEvenSpreadFen).toBeGreaterThan(0)
  })

  it('computes classic -20% loss => +25.00% breakeven and stop-loss levels',()=>{
    const r=calcBreakevenAndStops({costFen:2000,currentPriceFen:1600,heldQty:1000,stopPercents:[5,8,10]})
    expect(r.ok).toBe(true)
    expect(formatBpsPercent(r.unrealizedBps)).toBe('-20.00%')
    expect(formatBpsPercent(r.breakevenRiseBps)).toBe('+25.00%')
    expect(r.stops).toEqual([
      {percent:5,priceFen:1900,maxLossFen:100000},
      {percent:8,priceFen:1840,maxLossFen:160000},
      {percent:10,priceFen:1800,maxLossFen:200000},
    ])
    expect(formatFenYuan(r.unrealizedPnlFen)).toBe('-4,000.00')
  })

  it('classifies single-stock and industry warning lamps',()=>{
    const w=evaluatePositionWarnings({
      positions:[
        {instrumentId:'SH600030',label:'中信证券',weightPercent:15},
        {instrumentId:'SH600519',label:'贵州茅台',weightPercent:24},
        {instrumentId:'SZ300750',label:'宁德时代',weightPercent:35},
      ],
      industries:[{industry:'金融',weightPercent:40},{industry:'消费',weightPercent:55}],
      singleYellowPct:20,singleRedPct:30,industryYellowPct:35,industryRedPct:50,
    })
    expect(w.positions.map(x=>x.level)).toEqual(['ok','warn','danger'])
    expect(w.industries.map(x=>x.level)).toEqual(['warn','danger'])
  })
})
