import {expect,it} from 'vitest'
import {calculateFee} from './simulationFee'
import {availableSellQuantity, BUY_LOT, buyRatioQuantity, calculateOrderPreview, maxBuyCapacity, ORDER_FEE_RATES, sellRatioQuantity, stepLimitPrice} from './simulationOrderDraft'

function calculateBuyFee(qty:number,priceFen:number){return calculateFee(1,qty,priceFen,ORDER_FEE_RATES).feeFen}

it('computes the largest board-lot buy that fits available cash including the fee cap',()=>{
 // 1000 元可用（1000000 分）、限价 10.00 元（1000 分）：每手 100 股 = 100000 分 + 费用 501 分（佣金最低 500 + 过户费 1）
 const cap=maxBuyCapacity(1_000_000,1000)
 expect(cap.qty).toBe(900)
 expect(cap.amountFen).toBe(900_000)
 expect(cap.feeFen).toBe(calculateBuyFee(900,1000))
 expect(cap.totalFen).toBe(900_000+cap.feeFen)
 expect(cap.totalFen).toBeLessThanOrEqual(1_000_000)
 // 再加一手会超过可用资金
 expect(cap.amountFen+1000*100+calculateBuyFee(1000,1000)).toBeGreaterThan(1_000_000)
 // 冻结已在可用资金里扣除：可用资金 0 或负数时不能买
 expect(maxBuyCapacity(0,1000)).toEqual({qty:0,amountFen:0,feeFen:0,totalFen:0})
 expect(maxBuyCapacity(-5,1000).qty).toBe(0)
 // 不足一手（含费用）时返回 0
 expect(maxBuyCapacity(100_500,1000).qty).toBe(0)
 expect(maxBuyCapacity(100_501,1000).qty).toBe(100)
 // 非法输入
 expect(maxBuyCapacity(1_000_000,0).qty).toBe(0)
 expect(maxBuyCapacity(Number.NaN,1000).qty).toBe(0)
})

it('rounds buy quick ratios down to board lots and keeps 全部 at the full board-lot maximum',()=>{
 expect(BUY_LOT).toBe(100)
 expect(buyRatioQuantity(900,1,4)).toBe(200)
 expect(buyRatioQuantity(900,1,3)).toBe(300)
 expect(buyRatioQuantity(900,1,2)).toBe(400)
 expect(buyRatioQuantity(900,1,1)).toBe(900)
 expect(buyRatioQuantity(100,1,3)).toBe(0)
 expect(buyRatioQuantity(0,1,2)).toBe(0)
})

it('computes sell quick ratios from available shares (odd lots allowed) and subtracts frozen sell quantity',()=>{
 expect(sellRatioQuantity(300,1,4)).toBe(75)
 expect(sellRatioQuantity(300,1,3)).toBe(100)
 expect(sellRatioQuantity(300,1,2)).toBe(150)
 expect(sellRatioQuantity(300,1,1)).toBe(300)
 expect(sellRatioQuantity(0,1,2)).toBe(0)
 expect(availableSellQuantity(500,200)).toBe(300)
 expect(availableSellQuantity(500,600)).toBe(0)
 expect(availableSellQuantity(0,0)).toBe(0)
 expect(availableSellQuantity(Number.NaN,10)).toBe(0)
})

it('computes exact sell P&L preview matching SZ300921 example and stepLimitPrice helper',()=>{
 const preview=calculateOrderPreview({side:-1,qty:200,priceFen:1712,heldQty:200,holdingCostFen:315103,rates:ORDER_FEE_RATES})!
 expect(preview.amountFen).toBe(342400)
 expect(preview.commissionFen).toBe(500)
 expect(preview.stampFen).toBe(171)
 expect(preview.transferFen).toBe(3)
 expect(preview.feeFen).toBe(674)
 expect(preview.settlementFen).toBe(341726)
 expect(preview.allocatedCostFen).toBe(315103)
 expect(preview.realizedPnlFen).toBe(26623)
 expect(preview.returnPercent).toBeCloseTo(8.449,2)
 const buyPreview=calculateOrderPreview({side:1,qty:100,priceFen:1000,availableCashFen:1000000,rates:ORDER_FEE_RATES})!
 expect(buyPreview.settlementFen).toBe(100501)
 expect(buyPreview.cashAfterFen).toBe(899499)
 expect(stepLimitPrice('17.12',1)).toBe('17.13')
 expect(stepLimitPrice('17.12',-1)).toBe('17.11')
 expect(stepLimitPrice('0.01',-1)).toBe('0.01')
})
