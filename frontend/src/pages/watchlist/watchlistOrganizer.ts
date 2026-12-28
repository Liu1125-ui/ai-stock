import type {Summary} from '../../api/market'
export interface WatchlistTag{groups:string[];pin:boolean}
export type WatchlistQuotes=Record<string,Summary|undefined>
export type LegacyTag={pin?:boolean;group?:string}
export function tagMap(labels:{id:string;groups:string[];pinned:boolean}[]){
 const map:Record<string,WatchlistTag>={}
 for(const label of labels)map[label.id]={groups:[...label.groups],pin:label.pinned}
 return map
}
export function groupNameError(name:string){
 const trimmed=name.trim()
 const points=[...trimmed].length
 if(points<1||points>16)return '分组名称需为 1–16 个字符'
 if(/[\u0000-\u001F\u007F-\u009F]/.test(trimmed))return '分组名称不能包含控制字符'
 return ''
}
export function arrangeStocks<T extends {instrumentId:string}>(items:readonly T[],tags:Record<string,WatchlistTag>,quotes:WatchlistQuotes,filter:string,order:string){
 const matched=!filter?items:items.filter(item=>tags[item.instrumentId]?.groups.includes(filter))
 return [...matched].sort((a,b)=>{
  const x=a.instrumentId,y=b.instrumentId
  const pin=Number(!!tags[y]?.pin)-Number(!!tags[x]?.pin)
  if(pin||!order)return pin
  const field=order==='close'?'close':'dailyChangePercent'
  const left=quotes[x]?.[field],right=quotes[y]?.[field]
  if(left==null||right==null)return Number(left==null)-Number(right==null)
  return (Number(right)-Number(left))*(order==='loss'?-1:1)
 })
}
export function importPlan<T extends {instrumentId:string}>(items:readonly T[],legacy:Record<string,LegacyTag>,tags:Record<string,WatchlistTag>){
 const byGroup:Record<string,string[]>={},pins:string[]=[]
 let total=0
 for(const {instrumentId:id} of items){
  const old=legacy[id]
  if(!old)continue
  const current=tags[id]
  const group=(old.group||'').trim()
  const groupMissing=!!group&&groupNameError(group)===''&&!(current?.groups||[]).includes(group)
  const pinMissing=!!old.pin&&!current?.pin
  if(!groupMissing&&!pinMissing)continue
  total++
  if(groupMissing)byGroup[group]=[...(byGroup[group]||[]),id]
  if(pinMissing)pins.push(id)
 }
 return {byGroup,pins,total}
}
