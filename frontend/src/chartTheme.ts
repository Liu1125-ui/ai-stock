import {onMounted,onBeforeUnmount} from 'vue'
export function chartTheme(){
 return document.documentElement.classList.contains('dark')?'dark':undefined
}
function themeKey(){
 const root=document.documentElement
 return (root.classList.contains('dark')?'dark':'light')+':'+(root.dataset.quotePalette||'cn')
}
export function watchChartTheme(redraw:()=>void){
 let last=themeKey()
 const observer=new MutationObserver(()=>{
  const next=themeKey()
  if(next!==last){last=next;redraw()}
 })
 onMounted(()=>observer.observe(document.documentElement,{attributes:true,attributeFilter:['class','data-quote-palette']}))
 onBeforeUnmount(()=>observer.disconnect())
}