import {expect,it} from 'vitest'
import type {EquityPoint} from '../../api/backtest'
import {CHART_HEIGHT,CHART_WIDTH,buildEquityChart} from './equityChart'

function point(date:string,nav:string,drawdownPercent:string):EquityPoint{
  return {date,cashFen:0,positionQty:0,closeFen:1000,equityFen:1000,nav,drawdownPercent}
}

it('returns an empty geometry without points',()=>{
  const geometry=buildEquityChart([])
  expect(geometry.hasPoints).toBe(false)
  expect(geometry.navPath).toBe('')
  expect(geometry.width).toBe(CHART_WIDTH)
  expect(geometry.height).toBe(CHART_HEIGHT)
})

it('maps the lowest nav to the bottom and the highest to the top',()=>{
  const geometry=buildEquityChart([point('2026-01-05','1.000000','0.0000'),point('2026-01-06','1.200000','0.0000'),point('2026-01-07','0.900000','25.0000')])
  expect(geometry.hasPoints).toBe(true)
  expect(geometry.points).toHaveLength(3)
  expect(geometry.minNav).toBe('0.900000')
  expect(geometry.maxNav).toBe('1.200000')
  expect(geometry.maxDrawdownPercent).toBe('25.0000')
  const [,middle,last]=geometry.points
  expect(middle!.y).toBeLessThan(geometry.points[0]!.y)
  expect(last!.y).toBeGreaterThan(geometry.points[0]!.y)
  expect(geometry.navPath.startsWith('M')).toBe(true)
  expect(geometry.drawdownPath.split('L')).toHaveLength(3)
})

it('keeps a single point centred without dividing by zero',()=>{
  const geometry=buildEquityChart([point('2026-01-05','1.000000','0.0000')])
  expect(geometry.points[0]!.x).toBe(CHART_WIDTH/2)
  expect(Number.isFinite(geometry.points[0]!.y)).toBe(true)
})

it('reports a zero drawdown when the curve never falls',()=>{
  const geometry=buildEquityChart([point('2026-01-05','1.000000','0.0000'),point('2026-01-06','1.100000','0.0000')])
  expect(geometry.maxDrawdownPercent).toBe('0')
})
