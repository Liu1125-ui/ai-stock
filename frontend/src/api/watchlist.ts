import {request} from './auth'
export type MarketPreparation = 'PREPARING'|'RETRYING'|'COMPLETED'|'SOURCE_UNAVAILABLE'|'FAILED'|'UNSCHEDULED'|'STATUS_UNAVAILABLE'|'MODEL_UNAVAILABLE'|'INSUFFICIENT_HISTORY'|'CALENDAR_UNAVAILABLE'
export interface WatchlistItem{instrumentId:string;createdAt:string;marketPreparation?:MarketPreparation}
export interface WatchlistPage{items:WatchlistItem[];page:number;size:number;total:number}
export const listWatchlist=(page=1,size=20)=>request<WatchlistPage>(`/users/me/watchlist?page=${page}&size=${size}`)
export const addWatchlist=(id:string)=>request<WatchlistItem>('/users/me/watchlist','POST',{instrumentId:id})
export const removeWatchlist=(id:string)=>request<null>(`/users/me/watchlist/${encodeURIComponent(id)}`,'DELETE')
export const prepareViewedDaily=(id:string)=>request<{state:MarketPreparation}>('/users/me/watchlist/daily-preparation','POST',{instrumentId:id})


export interface WatchlistGroup{name:string;count:number}
export interface WatchlistLabelGroups{id:string;groups:string[];pinned:boolean}
export interface WatchlistGroupState{groups:WatchlistGroup[];labels:WatchlistLabelGroups[]}
export const watchlistGroups=()=>request<WatchlistGroupState>('/users/me/watchlist-groups')
export const updateWatchlistGroup=(input:{ids:string[];group:string;add:boolean})=>request<WatchlistGroupState>('/users/me/watchlist-groups/members','POST',input)
export const deleteWatchlistGroup=(group:string)=>request<WatchlistGroupState>('/users/me/watchlist-groups/delete','POST',{group})
export const updateWatchlistPins=(rows:{id:string;pin:boolean}[])=>request<unknown>('/users/me/watchlist-labels','POST',rows)
export interface WatchlistNote{noteId:string;instrumentId:string;body:string;predictionId:string|null;createdAt:string}
export const watchlistNotes=(instrumentId:string)=>request<WatchlistNote[]>(`/users/me/watchlist-notes/${encodeURIComponent(instrumentId)}`)
export const addWatchlistNote=(input:{noteId:string;instrumentId:string;body:string;predictionId?:string|null})=>request<WatchlistNote>('/users/me/watchlist-notes','POST',input)
