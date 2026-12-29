export type QuotePalette='cn'|'intl'|'cvd'

export interface QuotePaletteColors{
  rise:string
  fall:string
  flat:string
  riseBg:string
  fallBg:string
  border:string
  muted:string
}

export const quotePaletteLabels:Record<QuotePalette,string>={
  cn:'红涨绿跌',
  intl:'绿涨红跌',
  cvd:'色觉友好',
}

export function normalizePalette(value:unknown):QuotePalette{
  return isQuotePalette(value)?value:'cn'
}

export function isQuotePalette(value:unknown):value is QuotePalette{
  return value==='cn'||value==='intl'||value==='cvd'
}

export function applyQuotePalette(palette:QuotePalette,root?:HTMLElement|null){
  const target=root??(typeof document!=='undefined'?document.documentElement:null)
  if(target)target.dataset.quotePalette=palette
}

export function quotePaletteColors(palette?:QuotePalette,dark?:boolean):QuotePaletteColors{
  const root=typeof document!=='undefined'?document.documentElement:null
  const active=palette??(isQuotePalette(root?.dataset.quotePalette)?root!.dataset.quotePalette:'cn')
  const isDark=dark??!!root?.classList.contains('dark')
  if(active==='cvd'){
    return isDark
      ?{rise:'#ff9f4a',fall:'#7db4ff',flat:'#b6c6db',riseBg:'rgba(194,87,0,.25)',fallBg:'rgba(27,94,199,.28)',border:'#475a73',muted:'#b6c6db'}
      :{rise:'#c25700',fall:'#1b5ec7',flat:'#5f6f85',riseBg:'rgba(194,87,0,.13)',fallBg:'rgba(27,94,199,.12)',border:'#dbe3ed',muted:'#526179'}
  }
  if(active==='intl'){
    return isDark
      ?{rise:'#6ed8a6',fall:'#ff8f8f',flat:'#b6c6db',riseBg:'rgba(31,138,91,.24)',fallBg:'rgba(201,59,75,.25)',border:'#475a73',muted:'#b6c6db'}
      :{rise:'#1f8a5b',fall:'#c93b4b',flat:'#5f6f85',riseBg:'rgba(31,138,91,.12)',fallBg:'rgba(201,59,75,.11)',border:'#dbe3ed',muted:'#526179'}
  }
  return isDark
    ?{rise:'#ff8f8f',fall:'#6ed8a6',flat:'#b6c6db',riseBg:'rgba(201,59,75,.25)',fallBg:'rgba(31,138,91,.24)',border:'#475a73',muted:'#b6c6db'}
    :{rise:'#c93b4b',fall:'#1f8a5b',flat:'#5f6f85',riseBg:'rgba(201,59,75,.11)',fallBg:'rgba(31,138,91,.12)',border:'#dbe3ed',muted:'#526179'}
}