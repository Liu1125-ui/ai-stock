import {ref} from 'vue'
import {applyQuotePalette,isQuotePalette,normalizePalette,type QuotePalette} from '../components/market/quotePalette'

export const darkMode=ref(false)
export const quotePalette=ref<QuotePalette>('cn')
let currentOwner=''

function storageKey(owner:string){return 'stock:reading:'+owner}

export function readingHistoryKey(owner:string){return storageKey(owner)}
export function readingPendingKey(owner:string){return storageKey(owner)+':pending'}

export function initReadingPreferences(owner:string){
  currentOwner=owner
  let dark=false,palette:QuotePalette='cn'
  try{
    dark=localStorage.getItem(storageKey(owner)+':dark')==='true'
    const stored=localStorage.getItem(storageKey(owner)+':palette')
    palette=isQuotePalette(stored)?stored:'cn'
  }catch{/* storage may be unavailable */}
  darkMode.value=dark
  quotePalette.value=normalizePalette(palette)
  applyDark(dark)
  applyQuotePalette(quotePalette.value)
}

function applyDark(value:boolean){
  if(typeof document!=='undefined')document.documentElement.classList.toggle('dark',value)
}

export function setDarkMode(value:boolean){
  darkMode.value=value
  applyDark(value)
  if(currentOwner)try{localStorage.setItem(storageKey(currentOwner)+':dark',String(value))}catch{}
}

export function setQuotePalette(value:QuotePalette){
  quotePalette.value=normalizePalette(value)
  applyQuotePalette(quotePalette.value)
  if(currentOwner)try{localStorage.setItem(storageKey(currentOwner)+':palette',quotePalette.value)}catch{}
}

export function resetReadingPreferences(){
  currentOwner=''
  darkMode.value=false
  quotePalette.value='cn'
  applyDark(false)
  applyQuotePalette('cn')
}

export function clearReadingHistory(owner:string){
  try{
    sessionStorage.removeItem(storageKey(owner))
    sessionStorage.removeItem(storageKey(owner)+':pending')
  }catch{}
}