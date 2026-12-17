import {daily} from '../api/market'
import {signalCodes,signalText} from './userTools'
export type Monitor={id:string;date:string;result:string;seen:string}
const key=(owner:string)=>'stock:tech:'+owner
export function monitors(owner:string):Monitor[]{
 try{return JSON.parse(sessionStorage.getItem(key(owner))||'[]').filter((s:Monitor)=>/^(SH|SZ)[0-9]{6}$/.test(s.id)).slice(0,6)}catch{return []}
}
export function saveMonitors(owner:string,rows:Monitor[]){
 sessionStorage.setItem(key(owner),JSON.stringify(rows))
 window.dispatchEvent(new Event('stock:monitor-list'))
}
export async function scan(owner:string,alive:()=>boolean){
 for(const item of monitors(owner)){
  if(!alive())return
  let result='日线不完整，暂不判断',date='',hit=false
  try{
   const r=await daily(item.id)
   const bars=[...r.bars].sort((a,b)=>a.date.localeCompare(b.date))
   if(bars.length&&!r.missingTradingDates.length&&r.instrumentId===item.id&&r.state==='AVAILABLE'){
    const codes=signalCodes(bars)
    if(codes){
     date=bars.at(-1)!.date
     result=codes.length?codes.map(code=>signalText[code]).join('，'):'未命中技术条件'
     hit=codes.length>0
    }
   }
  }catch{result='行情读取失败，等待下次检查'}
  if(!alive())return
  const all=monitors(owner),target=all.find(x=>x.id===item.id)
  if(!target)continue
  target.result=result;target.date=date
  const notify=hit&&date>target.seen
  if(notify)target.seen=date
  try{saveMonitors(owner,all)}catch{continue}
  if(notify)window.dispatchEvent(new CustomEvent('stock:signal',{detail:{id:item.id,date,result}}))
 }
}
