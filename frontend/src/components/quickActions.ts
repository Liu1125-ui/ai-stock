export interface QuickOrderDetail{
  instrumentId:string
  name?:string
  close?:string|null
  side?:1|-1
  predictionId?:string
  predictionOriginDate?:string
  predictionCreatedAt?:string
}

export interface QuickAlertDetail{
  instrumentId:string
  name?:string
  close?:string|null
  ma20?:string|null
  cost?:string|null
}

export const QUICK_ORDER_EVENT='aistock:open-quick-order'
export const QUICK_ALERT_EVENT='aistock:open-quick-alert'

export function openQuickOrder(detail:QuickOrderDetail){
  if(typeof window==='undefined')return
  window.dispatchEvent(new CustomEvent<QuickOrderDetail>(QUICK_ORDER_EVENT,{detail}))
}

export function openQuickAlert(detail:QuickAlertDetail){
  if(typeof window==='undefined')return
  window.dispatchEvent(new CustomEvent<QuickAlertDetail>(QUICK_ALERT_EVENT,{detail}))
}
