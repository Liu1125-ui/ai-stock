import {summaries} from '../api/market'

/** 批量补齐已核验的股票中文简称；失败时静默回退到代码，不阻塞主列表渲染。 */
export async function fetchStockNames(ids:string[]):Promise<Map<string,string>>{
  const result=new Map<string,string>()
  const unique=[...new Set(ids.map(id=>id.trim()).filter(Boolean))]
  for(let start=0;start<unique.length;start+=100){
    try{
      const rows=await summaries(unique.slice(start,start+100))
      if(!Array.isArray(rows))continue
      for(const row of rows){
        const name=row.displayName?.trim()
        if(row.displayNameVerified&&name&&name!==row.instrumentId){
          result.set(row.instrumentId,name)
        }
      }
    }catch{
      // Keep stock codes visible when summary lookup is unavailable.
    }
  }
  return result
}

export function formatStockName(id:string,names?:ReadonlyMap<string,string>):string{
  const name=names?.get(id)
  return name?`${name}（${id}）`:id
}
