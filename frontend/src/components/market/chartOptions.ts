import type {EChartsOption} from 'echarts'
import type {DailyPoint,DailyResponse} from '../../api/market'
import {formatChangePercent,formatCompactAmount,formatDecimal} from './format'
import {quotePaletteColors,type QuotePalette} from './quotePalette'

export interface MarketChartSettings{
 showMa?:boolean
 showMa60?:boolean
 showMaExt?:boolean
 showBoll?:boolean
 showVolume?:boolean
 showMacd?:boolean
 showRsi?:boolean
 showKdj?:boolean
 showMarkPoint?:boolean
 palette?:QuotePalette
 dark?:boolean
}

const numeric=(text:string|null|undefined)=>text===null||text===undefined?null:Number(text)
const validNumeric=(text:string|null|undefined):number|null=>{
 const value=numeric(text)
 return value!==null&&Number.isFinite(value)?value:null
}
const html=(value:string)=>value.replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]??c))

function previousValidClose(bars:ReadonlyArray<DailyPoint>,index:number):string|null{
 for(let i=index-1;i>=0;i--){
  const bar=bars[i]
  if(bar.tradeStatus!==0&&validNumeric(bar.close)!==null)return bar.close
 }
 return null
}

export function chartPriceDigits(id?:string){
 return /^(SH|SZ)E\d{6}$/.test(id??'')?3:2
}
function signedText(amount:number|null,digits:number):string{
 if(amount===null||!Number.isFinite(amount))return '—'
 const rounded=formatDecimal(amount.toFixed(6),digits)
 if(Number(rounded)===0)return (0).toFixed(digits)
 return (amount<0?'-':'+')+rounded.replace(/^-/,'')
}

export function formatVolumeLots(volumeShares:string|null|undefined):string{
 if(volumeShares===null||volumeShares===undefined||!Number.isFinite(Number(volumeShares)))return '未提供'
 const lots=Number(volumeShares)/100
 if(lots>=10000)return formatDecimal((lots/10000).toFixed(6),2)+' 万手'
 return formatDecimal(lots.toFixed(2),0)+' 手'
}

export function chartBarStats(bars:ReadonlyArray<DailyPoint>,index:number){
 const bar=bars[index]
 if(!bar)return null
 const prevClose=previousValidClose(bars,index)
 const close=validNumeric(bar.close),high=validNumeric(bar.high),low=validNumeric(bar.low),prev=validNumeric(prevClose)
 const suspended=bar.tradeStatus===0
 const changeAmount=close!==null&&prev!==null?close-prev:null
 const changePercent=close!==null&&prev!==null&&prev!==0?(close-prev)/prev*100:null
 const amplitude=high!==null&&low!==null&&prev!==null&&prev!==0?(high-low)/prev*100:null
 return {bar,prevClose,suspended,close,high,low,prev,changeAmount,changePercent,amplitude}
}

function toneColor(value:number|null,prev:number|null,colors:ReturnType<typeof quotePaletteColors>){
 if(value===null||prev===null)return colors.flat
 return value>prev?colors.rise:value<prev?colors.fall:colors.flat
}

function tooltipHtml(digits:number,bars:ReadonlyArray<DailyPoint>,index:number,colors:ReturnType<typeof quotePaletteColors>){
 const stats=chartBarStats(bars,index)
 if(!stats)return ''
 const {bar,prevClose,suspended,close,high,low,prev}=stats
 const openValue=validNumeric(bar.open)
 const missing=(raw:string|null|undefined,places=2)=>raw===null||raw===undefined?'样本不足':formatDecimal(raw,places)
 const colored=(label:string,raw:string|null|undefined,value:number|null)=>{
  const color=toneColor(value,prev,colors)
  return `${label} <span style="color:${color}">${missing(raw,digits)}</span>`
 }
 const prevMissing=prevClose===null
 const changeAmountText=suspended?'停牌':prevMissing||stats.changeAmount===null?'—（前收缺失）':signedText(stats.changeAmount,digits)
 const changePctText=suspended?'停牌':prevMissing||stats.changePercent===null?'—（前收缺失）':formatChangePercent(stats.changePercent.toFixed(6))
 const amplitudeText=suspended?'停牌':prevMissing||stats.amplitude===null?'—（前收缺失）':formatDecimal(stats.amplitude.toFixed(6),2)+'%'
 const changeColor=toneColor(stats.changeAmount,0,colors)
 const indicator=(raw:string|null|undefined,places:number)=>suspended?'停牌':raw===null||raw===undefined?'样本不足':formatDecimal(raw,places)
 const maColor={ma5:'#315ed0',ma10:'#e29b24',ma20:'#7a68c7'}
 const maLine=(label:string,field:'ma5'|'ma10'|'ma20')=>`<span style="color:${maColor[field]}">● ${label}</span> ${indicator(bar[field],digits)}`
 const header=suspended?`<strong>${html(bar.date)} · 停牌</strong>`:`<strong>${html(bar.date)}</strong>`
 const openValueForColor=validNumeric(bar.open)
 return [
  header,
  `${colored('开',bar.open,openValueForColor)}　${colored('高',bar.high,high)}`,
  `${colored('低',bar.low,low)}　${colored('收',bar.close,close)}`,
  `<span style="color:${changeColor}">涨跌额 ${changeAmountText}　涨跌幅 ${changePctText}</span>`,
  `振幅 ${amplitudeText}`,
  `成交量 ${suspended?'停牌':formatVolumeLots(bar.volumeShares)}　成交额 ${formatCompactAmount(bar.amountYuan)}`,
  `${maLine('MA5','ma5')}　${maLine('MA10','ma10')}　${maLine('MA20','ma20')}${bar.ma60!==undefined&&bar.ma60!==null?`　<span style="color:#0d9488">● MA60</span> ${indicator(bar.ma60,digits)}`:''}`,
  ...(bar.bollMid!==undefined&&bar.bollMid!==null?[`BOLL 中 ${indicator(bar.bollMid,digits)}　上 ${indicator(bar.bollUpper,digits)}　下 ${indicator(bar.bollLower,digits)}`]:[]),
  `DIF ${indicator(bar.dif,4)}　DEA ${indicator(bar.dea,4)}　MACD ${indicator(bar.macd,4)}　RSI14 ${indicator(bar.rsi14,2)}`,
  ...(bar.kdjK!==undefined&&bar.kdjK!==null?[`K ${indicator(bar.kdjK,2)}　D ${indicator(bar.kdjD,2)}　J ${indicator(bar.kdjJ,2)}`]:[]),
 ].join('<br/>')
}

export function buildMarketChartOption(response:DailyResponse,settings:MarketChartSettings={}):EChartsOption{
 const config={
  showMa:true,showMa60:true,showMaExt:false,showBoll:false,showVolume:true,showMacd:true,showRsi:true,showKdj:false,showMarkPoint:false,
  ...settings,
 }
 const colors=quotePaletteColors(config.palette,config.dark)
 const digits=chartPriceDigits(response.instrumentId),bars=response.bars,dates=bars.map(b=>b.date)
 const hasVolume=config.showVolume&&bars.some(bar=>bar.volumeShares!==null)
 const hasMa60=config.showMa60&&bars.some(bar=>bar.ma60!==undefined&&bar.ma60!==null)
 const hasMaExt=config.showMaExt&&bars.some(bar=>bar.ma30||bar.ma120||bar.ma250)
 const hasBoll=config.showBoll&&bars.some(bar=>bar.bollMid!==undefined&&bar.bollMid!==null)
 const hasKdj=config.showKdj&&bars.some(bar=>bar.kdjK!==undefined&&bar.kdjK!==null)
 const panes:string[]=['main',...(hasVolume?['volume']:[]),...(config.showMacd?['macd']:[]),...(config.showRsi?['rsi']:[]),...(hasKdj?['kdj']:[])]
 const paneCount=panes.length
 const layouts:Record<number,Array<{left:number;right:number;top:number|string;height:string}>>={
  1:[{left:64,right:25,top:48,height:'82%'}],
  2:[{left:64,right:25,top:58,height:'64%'},{left:64,right:25,top:'76%',height:'14%'}],
  3:[{left:64,right:25,top:58,height:'52%'},{left:64,right:25,top:'64%',height:'13%'},{left:64,right:25,top:'81%',height:'11%'}],
  4:[{left:64,right:25,top:58,height:'39%'},{left:64,right:25,top:'51%',height:'11%'},{left:64,right:25,top:'66%',height:'11%'},{left:64,right:25,top:'81%',height:'10%'}],
  5:[{left:64,right:25,top:50,height:'27%'},{left:64,right:25,top:'40%',height:'10%'},{left:64,right:25,top:'54%',height:'10%'},{left:64,right:25,top:'68%',height:'10%'},{left:64,right:25,top:'82%',height:'10%'}],
 }
 const grid=layouts[paneCount]||layouts[5]
 const paneIndex=(name:string)=>panes.indexOf(name)
 const volumePane=paneIndex('volume'),macdPane=paneIndex('macd'),rsiPane=paneIndex('rsi'),kdjPane=paneIndex('kdj')
 const panesIndices=grid.map((_,i)=>i)
 const xAxis=panesIndices.map(i=>({type:'category' as const,data:dates,gridIndex:i,boundaryGap:true,axisLabel:{show:i===panesIndices.length-1}}))
 const yAxis=panesIndices.map(i=>({type:'value' as const,scale:panes[i]!=='rsi',gridIndex:i,splitNumber:3,axisLabel:{fontSize:11,...(panes[i]==='volume'?{formatter:(v:number)=>{const lots=v/100;if(lots>=10000)return (lots/10000).toFixed(lots>=100000?0:1)+'万手';return lots>=1?Math.round(lots)+'手':String(v)}}:{})}}))
 type LineField='ma5'|'ma10'|'ma20'|'ma30'|'ma60'|'ma120'|'ma250'|'bollMid'|'bollUpper'|'bollLower'|'dif'|'dea'|'rsi14'|'kdjK'|'kdjD'|'kdjJ'
 const line=(name:string,field:LineField,pane:number,color:string,dashed=false)=>({
  name,type:'line' as const,xAxisIndex:pane,yAxisIndex:pane,
  data:bars.map(b=>b.tradeStatus===0?null:validNumeric(b[field])),
  showSymbol:false,connectNulls:false,lineStyle:{width:dashed?1.2:1.5,color,...(dashed?{type:'dashed' as const}:{})},itemStyle:{color},
 })
 const markPoint=()=>{
  const valid=bars.map((bar,index)=>({bar,index,high:validNumeric(bar.high),low:validNumeric(bar.low)})).filter(item=>item.bar.tradeStatus!==0&&item.high!==null&&item.low!==null)
  if(!valid.length)return undefined
  const highItem=valid.reduce((best,item)=>item.high!>best.high!?item:best,valid[0]!)
  const lowItem=valid.reduce((best,item)=>item.low!<best.low!?item:best,valid[0]!)
  const latestClose=validNumeric(bars[bars.length-1]?.close)
  const highDrawdown=latestClose!==null&&highItem.high!>0?(latestClose-highItem.high!)/highItem.high!*100:null
  const lowDrawdown=latestClose!==null&&lowItem.low!>0?(latestClose-lowItem.low!)/lowItem.low!*100:null
  const deltaText=(value:number|null)=>value===null?'基于已加载窗口':`距现价 ${value>=0?'+':''}${value.toFixed(1)}%`
  return {
   symbol:'circle',symbolSize:7,silent:true,
   data:[
    {name:'窗口最高',coord:[highItem.bar.date,highItem.high!],value:formatDecimal(highItem.bar.high,digits),itemStyle:{color:colors.rise},label:{position:'top' as const,backgroundColor:colors.rise}},
    {name:'窗口最低',coord:[lowItem.bar.date,lowItem.low!],value:formatDecimal(lowItem.bar.low,digits),itemStyle:{color:colors.fall},label:{position:'bottom' as const,backgroundColor:colors.fall}},
   ],
   label:{show:true,color:config.dark?'#101720':'#fff',fontSize:11,lineHeight:14,padding:[3,6],borderRadius:5,formatter:(params:any)=>`${params.name} ${params.value} · ${params.name==='窗口最高'?deltaText(highDrawdown):deltaText(lowDrawdown)}`},
   tooltip:{formatter:(params:any)=>`${params.name} ${params.value}（基于已加载窗口）`},
  }
 }
 const series:EChartsOption['series']=[
  {name:'日线',type:'candlestick',xAxisIndex:0,yAxisIndex:0,data:bars.map(b=>{
    if(b.tradeStatus===0)return [null,null,null,null]
    const o=validNumeric(b.open),c=validNumeric(b.close),l=validNumeric(b.low),h=validNumeric(b.high)
    return o===null||c===null||l===null||h===null?[null,null,null,null]:[o,c,l,h]
   }),
   itemStyle:{color:colors.rise,color0:colors.fall,borderColor:colors.rise,borderColor0:colors.fall},...(config.showMarkPoint?{markPoint:markPoint()}:{})},
 ]
 if(config.showMa){
  series.push(line('MA5','ma5',0,'#315ed0'),line('MA10','ma10',0,'#e29b24'),line('MA20','ma20',0,'#7a68c7'))
 }
 if(hasMa60)series.push(line('MA60','ma60',0,'#0d9488'))
 if(hasMaExt)series.push(line('MA30','ma30',0,'#64748b'),line('MA120','ma120',0,'#b45309'),line('MA250','ma250',0,'#be185d'))
 if(hasBoll)series.push(line('BOLL中','bollMid',0,'#475569',true),line('BOLL上','bollUpper',0,colors.rise,true),line('BOLL下','bollLower',0,colors.fall,true))
 if(hasVolume&&volumePane>=0){
  series.push({name:'成交量',type:'bar',xAxisIndex:volumePane,yAxisIndex:volumePane,
   itemStyle:{color:colors.muted,opacity:0.78},
   data:bars.map(b=>{
    const close=validNumeric(b.close),open=validNumeric(b.open)
    const color=b.tradeStatus===0?colors.flat:close===null||open===null?colors.flat:close>open?colors.rise:close<open?colors.fall:colors.flat
    return {value:b.tradeStatus===0?null:validNumeric(b.volumeShares),itemStyle:{color,opacity:0.78}}
   })})
 }
 if(config.showMacd){
  series.push({name:'MACD柱',type:'bar',xAxisIndex:macdPane,yAxisIndex:macdPane,
   itemStyle:{color:colors.muted,opacity:0.88},
   data:bars.map(b=>{
    const value=b.tradeStatus===0?null:validNumeric(b.macd)
    return {value,itemStyle:{color:value===null?colors.flat:value>=0?colors.rise:colors.fall,opacity:0.88}}
   })})
  series.push(line('DIF','dif',macdPane,'#315ed0'),line('DEA','dea',macdPane,'#e29b24'))
 }
 if(config.showRsi&&rsiPane>=0)series.push(line('RSI14','rsi14',rsiPane,'#7a68c7'))
 if(hasKdj&&kdjPane>=0)series.push(line('K','kdjK',kdjPane,'#315ed0'),line('D','kdjD',kdjPane,'#e29b24'),line('J','kdjJ',kdjPane,'#be185d'))
 const legendData=[
  '日线',
  ...(config.showMa?['MA5','MA10','MA20']:[]),
  ...(hasMa60?['MA60']:[]),
  ...(hasMaExt?['MA30','MA120','MA250']:[]),
  ...(hasBoll?['BOLL中','BOLL上','BOLL下']:[]),
  ...(hasVolume?[{name:'成交量',itemStyle:{color:colors.muted}}]:[]),
  ...(config.showMacd?[{name:'MACD柱',itemStyle:{color:colors.muted}},'DIF','DEA']:[]),
  ...(config.showRsi?['RSI14']:[]),
  ...(hasKdj?['K','D','J']:[]),
 ]
 return {animation:false,legend:{top:6,left:52,data:legendData},
  grid,xAxis,yAxis,series,axisPointer:{link:[{xAxisIndex:'all'}]},
  dataZoom:[{type:'inside',xAxisIndex:panesIndices,start:0,end:100},{type:'slider',xAxisIndex:panesIndices,height:20,bottom:2,start:0,end:100}],
  tooltip:{trigger:'axis',confine:true,axisPointer:{type:'cross'},formatter:(params:unknown)=>{
   const entry=(Array.isArray(params)?params[0]:params) as {dataIndex?:number}|undefined
   const index=entry?.dataIndex
   return index===undefined?'':tooltipHtml(digits,bars,index,colors)
  }},
 } as EChartsOption
}