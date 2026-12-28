import {describe,expect,it} from 'vitest'
import {formatVolumeLots,chartBarStats,buildMarketChartOption} from './chartOptions'
import {quotePaletteColors} from './quotePalette'
import type {DailyPoint,DailyResponse} from '../../api/market'

const bar=(overrides:Partial<DailyPoint>&{date:string}):DailyPoint=>({
 open:'11',high:'12',low:'10',close:'11.5',volumeShares:'2000',amountYuan:'24000',
 ma5:'11.10',ma10:'10.90',ma20:'10.50',dif:'0.10',dea:'0.08',macd:'0.04',rsi14:'58.20',tradeStatus:1,
 ...overrides,
})
const bars:DailyPoint[]=[
 bar({date:'2026-09-21',open:'10',high:'11',low:'9.5',close:'11',ma5:null,ma10:null,ma20:null,dif:null,dea:null,macd:null,rsi14:null}),
 bar({date:'2026-09-22',open:'11',high:'13',low:'10.5',close:'12',volumeShares:'2000',amountYuan:'24000',macd:'0.12',rsi14:'60.50',ma5:'11.10',ma10:'10.90',ma20:'10.50'}),
 bar({date:'2026-09-23',open:'12',high:'12.2',low:'10.8',close:'11',volumeShares:'3000',amountYuan:'36000',macd:'-0.05',rsi14:'48.20'}),
 bar({date:'2026-09-24',open:'11',high:'11',low:'11',close:'11',volumeShares:null,amountYuan:null,ma5:null,ma10:null,ma20:null,dif:null,dea:null,macd:null,rsi14:null,tradeStatus:0}),
 bar({date:'2026-09-25',open:'11',high:'11.8',low:'10.9',close:'11.5',volumeShares:'4000',amountYuan:'46000',ma5:'11.20',ma10:'11.00',ma20:'10.60',macd:'0.02',rsi14:'55.00'}),
]
const response:DailyResponse={
 instrumentId:'SH600030',state:'AVAILABLE',versionId:'v',provider:'baostock',priceBasis:'RAW',lastTradeDate:'2026-09-25',
 fetchedAt:'2026-09-26T00:00:00Z',checkedThrough:null,requestedRange:{from:'2026-09-21',to:'2026-09-25'},actualRange:{from:'2026-09-21',to:'2026-09-25'},
 quality:'CALENDAR_UNKNOWN',freshness:'UNKNOWN',lastUpdateError:null,formulaVersion:'tech-v1',missingTradingDates:[],explanation:'日历未知',bars,
}
type Series={name:string;type:string;data:any[];connectNulls?:boolean;itemStyle?:Record<string,unknown>;markPoint?:any}
const series=(option:ReturnType<typeof buildMarketChartOption>)=>option.series as Series[]
const tooltip=(option:ReturnType<typeof buildMarketChartOption>,index:number)=>{
 const formatter=(option.tooltip as {formatter:(params:unknown)=>string}).formatter
 return formatter([{dataIndex:index}])
}

describe('chartBarStats and volume formatting',()=>{
 it('computes change, amplitude and skips suspended bars for previous close',()=>{
  const up=chartBarStats(bars,1)!
  expect(up.prevClose).toBe('11')
  expect(up.changeAmount).toBeCloseTo(1,6)
  expect(up.changePercent).toBeCloseTo(1/11*100,6)
  expect(up.amplitude).toBeCloseTo(2.5/11*100,6)
  const afterHalt=chartBarStats(bars,4)!
  expect(afterHalt.prevClose).toBe('11')
  expect(afterHalt.suspended).toBe(false)
  expect(chartBarStats(bars,3)?.suspended).toBe(true)
  expect(chartBarStats(bars,0)?.prevClose).toBeNull()
 })
 it('formats volume lots without inventing missing values',()=>{
  expect(formatVolumeLots('1500000')).toBe('1.50 万手')
  expect(formatVolumeLots('25000')).toBe('250 手')
  expect(formatVolumeLots(null)).toBe('未提供')
 })
})

describe('buildMarketChartOption P0 upgrades',()=>{
 it('colors volume bars by close versus open and MACD by sign',()=>{
  const option=buildMarketChartOption(response)
  const colors=quotePaletteColors('cn',false)
  const volume=series(option).find(s=>s.name==='成交量')!
  expect(volume.itemStyle?.color).toBe(colors.muted)
  expect(volume.data[1].itemStyle.color).toBe(colors.rise)
  expect(volume.data[2].itemStyle.color).toBe(colors.fall)
  expect(volume.data[1].itemStyle.opacity).toBe(0.78)
  expect(volume.data[3].value).toBeNull()
  const macd=series(option).find(s=>s.name==='MACD柱')!
  expect(macd.itemStyle?.color).toBe(colors.muted)
  expect(macd.data[1].itemStyle.color).toBe(colors.rise)
  expect(macd.data[2].itemStyle.color).toBe(colors.fall)
  expect(macd.data[3].value).toBeNull()
  const legendData=(option.legend as {data:unknown[]}).data
  expect(legendData).toContainEqual({name:'成交量',itemStyle:{color:colors.muted}})
  expect(legendData).toContainEqual({name:'MACD柱',itemStyle:{color:colors.muted}})
 })
 it('breaks indicator lines on suspended days instead of connecting across',()=>{
  const option=buildMarketChartOption(response)
  for(const name of ['MA5','MA10','MA20','DIF','DEA','RSI14']){
   const line=series(option).find(s=>s.name===name)!
   expect(line.connectNulls).toBe(false)
   expect(line.data[3]).toBeNull()
  }
 })
 it('renders rich tooltip with relative colors, amplitude, amount and explicit missing states',()=>{
  const option=buildMarketChartOption(response)
  const up=tooltip(option,1)
  expect(up).toContain('2026-09-22')
  expect(up).toContain('+1.00')
  expect(up).toContain('+9.09%')
  expect(up).toContain('22.73%')
  expect(up).toContain('2.40 万')
  expect(up).toContain('MA5')
  expect(up).toContain('11.10')
    const suspended=tooltip(option,3)
  expect(suspended).toContain('停牌')
  expect(suspended).toContain('涨跌额 停牌')
  expect(suspended).toContain('振幅 停牌')
  const first=tooltip(option,0)
  expect(first).toContain('前收缺失')
  expect(first).toContain('样本不足')
 })
 it('uses cvd palette and supports markPoint window labels',()=>{
  const option=buildMarketChartOption(response,{palette:'cvd',showMarkPoint:true})
  const cvd=quotePaletteColors('cvd',false)
  const candle=series(option).find(s=>s.type==='candlestick')!
  expect(candle.itemStyle?.color).toBe(cvd.rise)
  expect(candle.itemStyle?.color0).toBe(cvd.fall)
  const points=candle.markPoint?.data as Array<{name:string;coord:[string,number];value:string}>
  expect(points.map(p=>p.name)).toEqual(['窗口最高','窗口最低'])
  expect(points[0].value).toBe('13.00')
  expect(points[1].value).toBe('9.50')
  const formatter=candle.markPoint?.label?.formatter as (p:{name:string;value:string})=>string
  expect(formatter({name:'窗口最高',value:'13.00'})).toContain('距现价 -11.5%')
  expect(formatter({name:'窗口最低',value:'9.50'})).toContain('距现价 +21.1%')
 })
 it('reflows grid panes when volume or RSI is hidden',()=>{
  const full=buildMarketChartOption(response)
  expect((full.grid as unknown[]).length).toBe(4)
  const compact=buildMarketChartOption(response,{showVolume:false,showRsi:false})
  const grid=compact.grid as Array<{height:string}>
  expect(grid.length).toBe(2)
  expect(grid[0].height).toBe('64%')
  expect(series(compact).some(s=>s.name==='成交量')).toBe(false)
  expect(series(compact).some(s=>s.name==='RSI14')).toBe(false)
  const noMa=buildMarketChartOption(response,{showMa:false})
  expect(series(noMa).some(s=>s.name==='MA5')).toBe(false)
 })
})