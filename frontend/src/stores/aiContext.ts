import {ref} from 'vue'

export type AiContextKind='STOCK_ANALYSIS'|'PREDICTION'|'COMPARISON'|'PORTFOLIO'

export interface AiRecordContext{
 kind:AiContextKind
 label:string
 route:string
 recordId:string
 updatedAt:string
}

interface StoredContext extends AiRecordContext{userId:string}

const PREFIX='aistock:ai-context:'
const kinds:AiContextKind[]=['STOCK_ANALYSIS','PREDICTION','COMPARISON','PORTFOLIO']
const state=ref<Record<string,StoredContext>>({})

function storageKey(userId:string){return PREFIX+userId}
function cleanLabel(value:string){return [...value.trim()].slice(0,80).join('')}
function validRoute(value:string){return value.startsWith('/')&&!value.startsWith('//')&&!/[\u0000-\u001f\u007f]/.test(value)}

function load(userId:string){
 if(!userId||state.value[userId])return
 try{
  const raw=sessionStorage.getItem(storageKey(userId))
  if(!raw)return
  const value=JSON.parse(raw) as Partial<StoredContext>
  if(value.userId!==userId||!value.kind||!kinds.includes(value.kind)||typeof value.label!=='string'||typeof value.route!=='string'||!validRoute(value.route)||typeof value.recordId!=='string'||!value.recordId||typeof value.updatedAt!=='string')return
  state.value={...state.value,[userId]:{userId,kind:value.kind,label:cleanLabel(value.label),route:value.route,recordId:value.recordId,updatedAt:value.updatedAt}}
 }catch{/* 本机存储不可用或内容损坏时不展示上下文，不阻断页面。 */}
}

/** 只保存记录定位信息；不得传入问题/回答正文、金额、密钥或邮箱。 */
export function setAiContext(userId:string|undefined,context:AiRecordContext){
 if(!userId||!context||!kinds.includes(context.kind))return
 const label=cleanLabel(context.label)
 if(!label||!context.recordId||!context.recordId.trim()||!validRoute(context.route))return
 const value:StoredContext={userId,kind:context.kind,label,route:context.route,recordId:context.recordId,updatedAt:context.updatedAt||new Date().toISOString()}
 state.value={...state.value,[userId]:value}
 try{sessionStorage.setItem(storageKey(userId),JSON.stringify(value))}catch{/* 内存态仍可用；不阻断业务。 */}
}

export function currentAiContext(userId:string|undefined):AiRecordContext|null{
 if(!userId)return null
 load(userId)
 const value=state.value[userId]
 if(!value)return null
 return {kind:value.kind,label:value.label,route:value.route,recordId:value.recordId,updatedAt:value.updatedAt}
}

export function clearAiContext(userId:string|undefined){
 if(!userId)return
 const next={...state.value};delete next[userId];state.value=next
 try{sessionStorage.removeItem(storageKey(userId))}catch{/* ignore */}
}

/** 账号切换/退出时清空内存与本机上下文，避免下一账号看到上一账号记录。 */
export function clearAiContexts(){
 state.value={}
 try{
  for(let i=sessionStorage.length-1;i>=0;i--){const key=sessionStorage.key(i);if(key?.startsWith(PREFIX))sessionStorage.removeItem(key)}
 }catch{/* ignore */}
}
