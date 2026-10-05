export interface Profile {userId:string;email:string;nickname:string;role:'USER'|'ADMIN';status:'ENABLED'|'DISABLED';emailVerified:boolean;experimentAllowed:boolean;revision:number}
export interface Challenge {challengeId:string;expiresAt:string;resendAfter:string;state:'PENDING'|'ACCEPTED'|'SENT'|'FAILED'|'EXPIRED'}
export class ApiError extends Error {constructor(public code:string,message:string,public status:number){super(message)}}
let csrf:string|undefined
let csrfPending:Promise<void>|undefined
export function resetCsrf(){csrf=undefined;csrfPending=undefined}
export async function request<T>(path:string,method='GET',body?:unknown,retried=false):Promise<T>{
 if(method!=='GET'&&!csrf)await refreshCsrf()
 const headers=new Headers({'Accept':'application/json'})
 if(body!==undefined)headers.set('Content-Type','application/json')
 if(method!=='GET'&&csrf)headers.set('X-XSRF-TOKEN',csrf)
 let response:Response
 try{response=await fetch('/api/v1'+path,{method,credentials:'include',cache:'no-store',headers,body:body===undefined?undefined:JSON.stringify(body)})}
 catch{throw new ApiError('NETWORK_UNAVAILABLE','连接失败，请稍后重试',0)}
 let payload:{code:string;message?:string;data:T}
 try{payload=await response.json()}catch{throw new ApiError('INVALID_RESPONSE','服务响应异常，请稍后重试',response.status)}
 if(!response.ok){
  if(response.status===403&&payload.code==='ACCESS_DENIED'&&method!=='GET'&&!retried){resetCsrf();await refreshCsrf();return request<T>(path,method,body,true)}
  if(response.status===401){csrf=undefined;if(payload.code==='AUTH_REQUIRED'&&(path.startsWith('/users/')||path.startsWith('/admin/')||path.startsWith('/instruments')||path.startsWith('/predictions')||path==='/models'))window.dispatchEvent(new Event('aistock:auth-required'))}
  throw new ApiError(payload.code,payload.message||'操作未完成',response.status)
 }
 return payload.data
}
export async function refreshCsrf(){
 if(!csrfPending)csrfPending=request<{token:string}>('/auth/csrf').then(result=>{csrf=result.token}).finally(()=>{csrfPending=undefined})
 await csrfPending
}
export const me=()=>request<Profile>('/users/me')
export const requestChallenge=(email:string)=>request<Challenge>('/auth/registration-challenges','POST',{email})
export const challengeStatus=(id:string)=>request<Challenge>('/auth/registration-challenges/'+encodeURIComponent(id))
export const register=(form:{registrationRequestId:string;challengeId:string;email:string;code:string;password:string;nickname:string})=>request<{userId:string;replayed:boolean}>('/auth/register','POST',form)
export async function login(email:string,password:string){const result=await request('/auth/login','POST',{email,password});resetCsrf();await refreshCsrf();return result}
export async function logout(){await request('/auth/logout','POST');resetCsrf();await refreshCsrf()}
export const rename=(nickname:string,revision:number)=>request<Profile>('/users/me','PATCH',{nickname,revision})
export async function changePassword(currentPassword:string,newPassword:string){await request('/users/me/password','PUT',{currentPassword,newPassword});resetCsrf();await refreshCsrf()}
