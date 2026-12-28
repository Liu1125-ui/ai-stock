import type {EquityPoint} from '../../api/backtest'

/**
 * 净值与回撤曲线几何：只做展示定位，坐标允许浮点；
 * 金额与费率不在此处计算，净值与回撤均取后端给出的定长小数字符串。
 */
export interface ChartPoint{x:number;y:number;drawdownY:number;date:string;nav:string;drawdownPercent:string}
export interface EquityChartGeometry{
  width:number
  height:number
  navPath:string
  drawdownPath:string
  points:ChartPoint[]
  minNav:string
  maxNav:string
  maxDrawdownPercent:string
  hasPoints:boolean
}

export const CHART_WIDTH=640
export const CHART_HEIGHT=200
const PADDING=12

export function buildEquityChart(points:EquityPoint[],extraNavValues?:number[]):EquityChartGeometry{
  const width=CHART_WIDTH,height=CHART_HEIGHT
  if(!points.length){
    return {width,height,navPath:'',drawdownPath:'',points:[],minNav:'0',maxNav:'0',maxDrawdownPercent:'0',hasPoints:false}
  }
  const navs=points.map(point=>toNumber(point.nav))
  const extra=(extraNavValues??[]).filter(v=>Number.isFinite(v))
  const drawdowns=points.map(point=>toNumber(point.drawdownPercent))
  const minNav=Math.min(...navs),maxNav=Math.max(...navs)
  const scaleMin=extra.length?Math.min(minNav,...extra):minNav
  const scaleMax=extra.length?Math.max(maxNav,...extra):maxNav
  const maxDrawdown=Math.max(0,...drawdowns)
  const innerWidth=width-PADDING*2,innerHeight=height-PADDING*2
  const navSpan=scaleMax-scaleMin||1
  const drawdownSpan=maxDrawdown||1
  const count=points.length
  const chartPoints:ChartPoint[]=points.map((point,index)=>{
    const x=count===1?width/2:PADDING+(index/(count-1))*innerWidth
    const yNav=PADDING+innerHeight-((navs[index]??scaleMin)-scaleMin)/navSpan*innerHeight
    const yDrawdown=PADDING+innerHeight-(drawdowns[index]??0)/drawdownSpan*innerHeight
    return {x:round(x),y:round(yNav),date:point.date,nav:point.nav,drawdownPercent:point.drawdownPercent,drawdownY:round(yDrawdown)}
  })
  return {
    width,
    height,
    navPath:toPath(chartPoints.map(point=>[point.x,point.y])),
    drawdownPath:toPath(chartPoints.map(point=>[point.x,point.drawdownY])),
    points:chartPoints,
    minNav:points[navs.indexOf(minNav)]?.nav??points[0]!.nav,
    maxNav:points[navs.indexOf(maxNav)]?.nav??points[0]!.nav,
    maxDrawdownPercent:maxDrawdown>0?points[drawdowns.indexOf(maxDrawdown)]?.drawdownPercent??'0':'0',
    hasPoints:true,
  }
}

function toNumber(value:string):number{
  const parsed=Number(value)
  return Number.isFinite(parsed)?parsed:0
}

function round(value:number):number{
  return Math.round(value*100)/100
}

function toPath(coordinates:[number,number][]):string{
  return coordinates.map(([x,y],index)=>(index===0?'M':'L')+x+' '+y).join(' ')
}
