import {onMounted,onBeforeUnmount} from 'vue'
export function chartTheme(){
 return document.documentElement.classList.contains('dark')?'dark':undefined
}
export function watchChartTheme(redraw:()=>void){
 let last=chartTheme()
 const observer=new MutationObserver(()=>{
  const next=chartTheme()
  if(next!==last){last=next;redraw()}
 })
 onMounted(()=>observer.observe(document.documentElement,{attributes:true,attributeFilter:['class']}))
 onBeforeUnmount(()=>observer.disconnect())
}
