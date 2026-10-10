import {request} from './auth'
export interface Message {
 id:string;triggerId:string;ruleId:string;instrumentId:string;tradeDate:string;condition:string;threshold:string;
 rawClose:string|null;previousBackwardClose:string|null;currentBackwardClose:string|null;definition:string;
 evidenceId:string;rawVersionId:string;capturedAt:string;createdAt:string;readAt:string|null
}
export interface MessagePage {items:Message[];page:number;size:number;total:number;unreadCount:number}
export interface TriggerPage {items:Message[];page:number;size:number;total:number}
export const listMessages=(page=1,size=20,unreadOnly=false)=>request<MessagePage>(`/messages?page=${page}&size=${size}&unreadOnly=${unreadOnly}`)
export const unreadCount=()=>request<{unreadCount:number}>('/messages/unread-count')
export const markRead=(id:string)=>request<Message>(`/messages/${encodeURIComponent(id)}/read`,'PATCH',{})
export const markBatchRead=(ids:string[])=>request<{items:Message[]}>('/messages/read','POST',{ids})
export const listAlertTriggers=(id:string,page=1)=>request<TriggerPage>(`/alerts/${encodeURIComponent(id)}/triggers?page=${page}&size=20`)
