import {computed,ref} from 'vue'

export interface CompareTrayItem{
  instrumentId:string
  name?:string
}

export const COMPARE_TRAY_LIMIT=3
const VALID_ID=/^(SH|SZ|HK)[0-9]{5,6}$/

const items=ref<CompareTrayItem[]>([])
const notice=ref('')
let currentOwner=''

function storageKey(owner:string){return 'stock:compare-tray:'+owner}

function persist(){
  if(!currentOwner)return
  try{sessionStorage.setItem(storageKey(currentOwner),JSON.stringify(items.value))}catch{}
}

export function syncCompareTrayOwner(owner:string){
  if(owner===currentOwner)return
  currentOwner=owner
  notice.value=''
  if(!owner){items.value=[];return}
  try{
    const raw=JSON.parse(sessionStorage.getItem(storageKey(owner))||'[]')
    if(Array.isArray(raw)){
      const seen=new Set<string>()
      items.value=raw
        .filter((item):item is CompareTrayItem=>!!item&&typeof item.instrumentId==='string'&&VALID_ID.test(item.instrumentId))
        .filter(item=>{if(seen.has(item.instrumentId))return false;seen.add(item.instrumentId);return true})
        .slice(0,COMPARE_TRAY_LIMIT)
        .map(item=>({instrumentId:item.instrumentId,name:typeof item.name==='string'&&item.name.trim()?item.name.trim():undefined}))
    }else items.value=[]
  }catch{items.value=[]}
}

export function clearCompareTray(owner?:string){
  const target=owner??currentOwner
  items.value=[]
  notice.value=''
  if(target)try{sessionStorage.removeItem(storageKey(target))}catch{}
}

export function hasCompareTray(instrumentId:string){
  return items.value.some(item=>item.instrumentId===instrumentId)
}

export function addCompareTray(instrumentId:string,name?:string):boolean{
  const id=instrumentId.trim().toUpperCase()
  if(!VALID_ID.test(id)){notice.value='仅支持加入沪深或港股试点代码。';return false}
  if(hasCompareTray(id)){notice.value=`${name||id} 已在对比篮中。`;return true}
  if(items.value.length>=COMPARE_TRAY_LIMIT){notice.value=`对比篮最多暂存 ${COMPARE_TRAY_LIMIT} 只股票，请先移除一只。`;return false}
  items.value=[...items.value,{instrumentId:id,name:name&&name.trim()&&name.trim()!==id?name.trim():undefined}]
  notice.value=''
  persist()
  return true
}

export function removeCompareTray(instrumentId:string){
  const id=instrumentId.trim().toUpperCase()
  items.value=items.value.filter(item=>item.instrumentId!==id)
  notice.value=''
  persist()
}

export function toggleCompareTray(instrumentId:string,name?:string){
  const id=instrumentId.trim().toUpperCase()
  if(hasCompareTray(id)){removeCompareTray(id);return false}
  return addCompareTray(id,name)
}

export function useCompareTray(){
  return {
    items,
    notice,
    count:computed(()=>items.value.length),
    full:computed(()=>items.value.length>=COMPARE_TRAY_LIMIT),
    canCompare:computed(()=>items.value.length>=2),
    compareQuery:computed(()=>items.value.map(item=>item.instrumentId).join(',')),
    has:hasCompareTray,
    add:addCompareTray,
    remove:removeCompareTray,
    toggle:toggleCompareTray,
    clear:()=>clearCompareTray(),
  }
}
