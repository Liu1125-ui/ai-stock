const formatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  dateStyle: 'medium',
  timeStyle: 'short',
})
export function savedTime(value:string){
  const clean=value.trim()
  if(/^\d{4}-\d{2}-\d{2}$/.test(clean))return clean
  const date=new Date(clean)
  return Number.isNaN(date.getTime())?value:formatter.format(date)
}