import {request} from './auth'
export type MarketPreparation = 'PREPARING'|'RETRYING'|'COMPLETED'|'SOURCE_UNAVAILABLE'|'FAILED'|'UNSCHEDULED'|'STATUS_UNAVAILABLE'|'MODEL_UNAVAILABLE'|'INSUFFICIENT_HISTORY'|'CALENDAR_UNAVAILABLE'
export interface WatchlistItem{instrumentId:string;createdAt:string;marketPreparation?:MarketPreparation}
export interface WatchlistPage{items:WatchlistItem[];page:number;size:number;total:number}
export const listWatchlist=(page=1,size=20)=>request<WatchlistPage>(`/users/me/watchlist?page=${page}&size=${size}`)
export const addWatchlist=(id:string)=>request<WatchlistItem>('/users/me/watchlist','POST',{instrumentId:id})
export const removeWatchlist=(id:string)=>request<null>(`/users/me/watchlist/${encodeURIComponent(id)}`,'DELETE')
export const prepareViewedDaily=(id:string)=>request<{state:MarketPreparation}>('/users/me/watchlist/daily-preparation','POST',{instrumentId:id})
