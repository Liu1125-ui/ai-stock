import {expect,it} from 'vitest'
import {formatFen,formatPercent,reconcileLedger,signedCorrection,todayShanghai} from './portfolioLedgerView'
import type {LedgerTransaction,PortfolioLedgerState} from '../../api/portfolioLedger'

it('formats integer fen without floating point arithmetic',()=>{
  expect(formatFen(0)).toBe('0.00')
  expect(formatFen(5)).toBe('0.05')
  expect(formatFen(123456)).toBe('1234.56')
  expect(formatFen(-100000)).toBe('-1000.00')
  expect(formatFen(null)).toBe('—')
  expect(formatFen(Number.NaN)).toBe('—')
  expect(formatPercent(2.035)).toBe('2.04%')
  expect(formatPercent(null)).toBe('—')
})

it('formats Shanghai date and signed correction values',()=>{
  expect(todayShanghai(new Date('2026-09-30T15:59:00Z'))).toBe('2026-09-30')
  expect(todayShanghai(new Date('2026-09-30T16:00:00Z'))).toBe('2026-10-01')
  expect(signedCorrection(0)).toBe('—')
  expect(signedCorrection(10)).toBe('+10')
  expect(signedCorrection(-5)).toBe('-5')
})

it('reconciles opening, buy, sell, correction and ending quantities by stock',()=>{
  const state={
    active:true,startDate:'2026-09-01',revision:4,cashFen:435200,
    openingPositions:[{instrumentId:'SH600030',quantity:100,averageCost:'10.000000'}],
    positions:[{instrumentId:'SH600030',quantity:70,averageCost:'10.071429'},{instrumentId:'SZ000002',quantity:110,averageCost:'20.050000'}],
    transactionCount:4,openedAt:'2026-09-01T00:00:00Z'
  } satisfies PortfolioLedgerState
  const rows=[
    {seq:1,txId:'1',type:'BUY',instrumentId:'SZ000002',tradeDate:'2026-09-01',quantity:100,priceFen:2000,feeFen:500,amountFen:-200500,note:'',createdAt:''},
    {seq:2,txId:'2',type:'SELL',instrumentId:'SH600030',tradeDate:'2026-09-02',quantity:40,priceFen:1050,feeFen:200,amountFen:41800,note:'',createdAt:''},
    {seq:3,txId:'3',type:'CORRECTION',instrumentId:'SZ000002',tradeDate:'2026-09-04',quantity:10,priceFen:null,feeFen:0,amountFen:-100,note:'补记',createdAt:''},
    {seq:4,txId:'4',type:'DEPOSIT',instrumentId:null,tradeDate:'2026-09-04',quantity:null,priceFen:null,feeFen:0,amountFen:100000,note:'',createdAt:''}
  ] as LedgerTransaction[]
  expect(reconcileLedger(state,rows)).toEqual([
    {instrumentId:'SH600030',opening:100,buy:0,sell:40,correction:0,ending:70,averageCost:'10.071429'},
    {instrumentId:'SZ000002',opening:0,buy:100,sell:0,correction:10,ending:110,averageCost:'20.050000'}
  ])
})
