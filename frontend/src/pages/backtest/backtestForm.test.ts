import {expect,it} from 'vitest'
import {
  EMPTY_FORM,formatFenToYuan,formatPpmToRate,parseRateToPpm,toStrategyForm,toStrategyInput,validateStrategyForm,winRateLabel,
  type StrategyForm,
} from './backtestForm'

const base:StrategyForm={
  ...EMPTY_FORM,
  name:'双均线策略',
  kind:'DUAL_MA',
  instrumentId:'sh600030',
  startDate:'2026-01-05',
  endDate:'2026-01-09',
  initialCapitalYuan:'10000.00',
  commissionWan:'2.5',
  minCommissionYuan:'5',
  stampQian:'5',
  transferWan:'0.1',
  slippageWan:'2',
  shortWindow:'2',
  longWindow:'3',
}

it('converts yuan text to integer fen without floating point',()=>{
  expect(formatFenToYuan(1_000_000)).toBe('10000.00')
  expect(formatFenToYuan(5)).toBe('0.05')
  expect(formatFenToYuan(0)).toBe('0.00')
  expect(formatFenToYuan(-1234)).toBe('-12.34')
  expect(formatFenToYuan(1.5)).toBe('—')
})

it('converts rate text to integer ppm for both units',()=>{
  expect(parseRateToPpm('2.5','wan')).toBe(250)
  expect(parseRateToPpm('0.1','wan')).toBe(10)
  expect(parseRateToPpm('5','qian')).toBe(5000)
  expect(parseRateToPpm('0.5','qian')).toBe(500)
  expect(parseRateToPpm('100','wan')).toBe(10000)
  expect(parseRateToPpm('101','wan')).toBeNull()
  expect(parseRateToPpm('1.234','wan')).toBeNull()
  expect(parseRateToPpm('-1','wan')).toBeNull()
  expect(parseRateToPpm('abc','qian')).toBeNull()
})

it('formats ppm back to rate text for redisplay',()=>{
  expect(formatPpmToRate(250,'wan')).toBe('2.5')
  expect(formatPpmToRate(10,'wan')).toBe('0.1')
  expect(formatPpmToRate(5000,'qian')).toBe('5')
  expect(formatPpmToRate(1000,'qian')).toBe('1')
  expect(formatPpmToRate(-1,'wan')).toBe('')
})

it('accepts a valid dual moving average form',()=>{
  expect(validateStrategyForm(base)).toEqual([])
})

it('rejects invalid names, codes, dates, capital, rates and windows',()=>{
  const fields=(form:StrategyForm)=>validateStrategyForm(form).map(error=>error.field)
  expect(fields({...base,name:'   '})).toContain('name')
  expect(fields({...base,name:'名'.repeat(41)})).toContain('name')
  expect(fields({...base,instrumentId:'600030'})).toContain('instrumentId')
  expect(fields({...base,startDate:'2009-12-31'})).toContain('startDate')
  expect(fields({...base,endDate:'2026-01-01'})).toContain('endDate')
  expect(fields({...base,endDate:'2029-01-06'})).toContain('endDate')
  expect(fields({...base,initialCapitalYuan:'999.99'})).toContain('initialCapitalYuan')
  expect(fields({...base,initialCapitalYuan:'100000000.01'})).toContain('initialCapitalYuan')
  expect(fields({...base,commissionWan:'200'})).toContain('commissionWan')
  expect(fields({...base,minCommissionYuan:'1000.01'})).toContain('minCommissionYuan')
  expect(fields({...base,shortWindow:'1'})).toContain('shortWindow')
  expect(fields({...base,longWindow:'251'})).toContain('longWindow')
  expect(fields({...base,shortWindow:'3',longWindow:'3'})).toContain('shortWindow')
})

it('accepts a three year window including the leap-day boundary',()=>{
  expect(validateStrategyForm({...base,startDate:'2024-02-29',endDate:'2027-02-28'})).toEqual([])
  expect(validateStrategyForm({...base,startDate:'2024-02-29',endDate:'2027-03-01'}).map(error=>error.field)).toContain('endDate')
})

it('ignores window fields for buy and hold strategies',()=>{
  const hold:StrategyForm={...base,kind:'BUY_HOLD',shortWindow:'',longWindow:''}
  expect(validateStrategyForm(hold)).toEqual([])
  expect(toStrategyInput(hold,'11111111-1111-1111-1111-111111111111').parameters).toEqual({shortWindow:null,longWindow:null})
})

it('builds a submit body with integer amounts and upper-cased instrument code',()=>{
  const input=toStrategyInput(base,'11111111-1111-1111-1111-111111111111')
  expect(input.strategyId).toBe('11111111-1111-1111-1111-111111111111')
  expect(input.instrumentId).toBe('SH600030')
  expect(input.initialCapitalFen).toBe(1_000_000)
  expect(input.fees).toEqual({commissionPpm:250,minCommissionFen:500,stampPpm:5000,transferPpm:10,slippagePpm:200})
  expect(input.parameters).toEqual({shortWindow:2,longWindow:3})
})

it('round-trips a saved strategy back into the form',()=>{
  const form=toStrategyForm({
    strategyId:'11111111-1111-1111-1111-111111111111',name:'买入持有',kind:'BUY_HOLD',instrumentId:'SZ000002',
    startDate:'2026-01-05',endDate:'2026-01-09',initialCapitalFen:1_000_000,
    fees:{commissionPpm:250,minCommissionFen:500,stampPpm:5000,transferPpm:10,slippagePpm:200},
    parameters:{shortWindow:null,longWindow:null},createdAt:'2026-01-10T00:00:00Z',
  })
  expect(form.initialCapitalYuan).toBe('10000.00')
  expect(form.commissionWan).toBe('2.5')
  expect(form.stampQian).toBe('5')
  expect(form.transferWan).toBe('0.1')
  expect(form.shortWindow).toBe('')
  expect(validateStrategyForm(form)).toEqual([])
})

it('shows 暂无数据 instead of zero when there is no closed trade',()=>{
  expect(winRateLabel(null)).toBe('暂无数据')
  expect(winRateLabel('')).toBe('暂无数据')
  expect(winRateLabel('100.0000')).toBe('100.0000%')
})
