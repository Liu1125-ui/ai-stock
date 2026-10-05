import {defineStore} from 'pinia'
import {computed,ref,watch} from 'vue'
import * as api from '../api/auth'
export const useAuthStore=defineStore('auth',()=>{
 const profile=ref<api.Profile|null>(null);const loaded=ref(false)
 watch(()=>profile.value?.userId,(next,previous)=>{if(next!==previous)api.invalidateAuthenticatedRequests()},{flush:'sync'})
 const isAdmin=computed(()=>profile.value?.role==='ADMIN')
 async function refresh(){try{profile.value=await api.me();loaded.value=true}catch(error){if((error as {status?:number}).status===401){profile.value=null;loaded.value=true}else{loaded.value=false;throw error}}}
 async function signIn(email:string,password:string){await api.login(email,password);await refresh()}
 async function signOut(){await api.logout();profile.value=null;loaded.value=true}
 function forget(){profile.value=null;loaded.value=false}
 return {profile,loaded,isAdmin,refresh,signIn,signOut,forget}
})
