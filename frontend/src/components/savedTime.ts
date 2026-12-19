const formatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  dateStyle: 'medium',
  timeStyle: 'short',
})
export function savedTime(value:string){
  const date=new Date(value)
  return Number.isNaN(date.getTime())?value:formatter.format(date)
}