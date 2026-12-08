const {spawn}=require('node:child_process')
const {mkdtemp,readFile}=require('node:fs/promises')
const {tmpdir}=require('node:os')
const {join}=require('node:path')
const assert=require('node:assert/strict')
async function until(fn, timeout=15000){
 const limit=Date.now()+timeout
 while(Date.now()<limit){
  const result=await Promise.resolve().then(fn).catch(()=>null)
  if(result)return result
  await new Promise(r=>setTimeout(r,150))
 }
 throw Error('Timed out waiting for browser check')
}
async function main(){
 const fixturePath=process.env.AISTOCK_TUSHARE_PROBE_UI_FIXTURE
 const batchFixture=fixturePath?JSON.parse(await readFile(fixturePath,'utf8')):null
 const profile=await mkdtemp(join(tmpdir(),'aistock-home-edge-'))
 const edge=spawn('C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',['--headless=new','--no-first-run','--no-default-browser-check','--remote-debugging-port=0','--user-data-dir='+profile,'about:blank'],{windowsHide:true,stdio:'ignore'})
 let socket
 try{
  const port=await until(async()=>(await readFile(join(profile,'DevToolsActivePort'),'utf8')).split(/\r?\n/)[0])
  const targets=await (await fetch('http://127.0.0.1:'+port+'/json/list')).json()
  socket=new WebSocket(targets.find(target=>target.type==='page').webSocketDebuggerUrl)
  await new Promise((resolve,reject)=>{socket.onopen=resolve;socket.onerror=reject})
  let serial=0
  const pending=new Map()
  socket.onmessage=event=>{
   const data=JSON.parse(event.data)
   if(!pending.has(data.id))return
   const {resolve,reject}=pending.get(data.id)
   pending.delete(data.id)
   if(data.error)reject(Error(data.error.message))
   else resolve(data.result)
  }
  function call(method,params={}){
   return new Promise((resolve,reject)=>{
    const id=++serial
    pending.set(id,{resolve,reject})
    socket.send(JSON.stringify({id,method,params}))
   })
  }
  async function run(expression){
   const response=await call('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true})
   if(response.exceptionDetails)throw Error(response.exceptionDetails.text)
   return response.result.value
  }
  await call('Page.enable')
  await call('Page.addScriptToEvaluateOnNewDocument',{source:'('+function(batchFixture){
   const request=window.fetch.bind(window)
   window.checkMutations=0
   window.analysisReads=0
   window.fetch=(url,options)=>{
    const path=new URL(url,location.href).pathname
    if(!path.startsWith('/api/v1/'))return request(url,options)
    if(options?.method!=='GET')window.checkMutations++
    if(batchFixture&&options?.method==='GET'){
     const dailyUrl='/api/v1/instruments/'+batchFixture.stock
     const realResponse=path==='/api/v1/instruments'?batchFixture.search:
         path===dailyUrl?batchFixture.instrument:path===dailyUrl+'/daily'?batchFixture.daily:null
     if(realResponse)return Promise.resolve(new Response(JSON.stringify(realResponse),{
      headers:{'Content-Type':'application/json'}
     }))
    }
    const instrumentId='SH600030',versionId='version-current',date='2026-10-23'
    const range={from:'2026-08-01',to:date}
    const common={instrumentId,versionId,provider:'Baostock',lastTradeDate:date,priceBasis:'RAW',state:'AVAILABLE',freshness:'STALE',lastUpdateError:null}
    const empty={configured:true,latestAttempt:null,items:[],page:1,size:20,total:0,unreadCount:0}
    let data=path.endsWith('/instruments')?{...empty,items:[{instrumentId,ticker:instrumentId,displayName:'中信证券',displayNameVerified:true,listingStatus:'ACTIVE',summary:common}]}:empty
    if(path.endsWith('/auth/csrf'))data={token:'fixture-csrf'}
    if(path.endsWith('/users/me/watchlist')){
     const item={instrumentId,createdAt:'2026-10-23T06:00:00Z',marketPreparation:window.fixtureReady?'COMPLETED':'PREPARING'}
     if(options?.method==='POST'){
      if(JSON.parse(options.body).instrumentId!==instrumentId)throw Error('Unexpected stock')
      window.fixtureAdded=true
      data=item
     }else if(window.fixtureAdded)data={...empty,items:[item],total:1}
    }
    if(path.endsWith('/instruments/summaries')){
     data=window.fixtureAdded?[{...common,
       state:window.fixtureReady?'AVAILABLE':'NO_DATA',
       forecastReadiness:window.fixtureReady?'READY':'NO_DATA',
       lastTradeDate:window.fixtureReady?date:null,
     }]:[]
    }
    if(path.endsWith('/models'))data={items:[{modelId:'fixture-model',artifactId:'Transformer 示例',window:60,horizon:5,instruments:[instrumentId],recommended:true}]}
    if(path.endsWith('/users/me'))data={userId:'browser-fixture',nickname:'测试用户',role:'USER'}
    if(path.endsWith('/instruments/'+instrumentId))data={instrumentId,displayName:'中信证券',displayNameVerified:true,listingStatus:'ACTIVE',summary:common}
    if(path.endsWith('/daily'))data={...common,formulaVersion:'tech-v1',requestedRange:range,actualRange:range,checkedThrough:date,missingTradingDates:['2026-10-22'],explanation:'样本行情',bars:[{date,open:'20',high:'21',low:'19',close:'20',tradeStatus:1,volumeShares:'1000',amountYuan:null,ma5:'20',ma10:null,ma20:null,dif:null,dea:null,macd:null,rsi14:null}]}
    if(path.endsWith('/stock-analyses')){
     window.analysisReads++
     data={...empty,total:1,items:[{analysisId:'fixture-analysis',createdAt:'2026-10-23T06:00:00Z',context:{...range,instrumentId,marketVersionId:'version-original',provider:'Baostock',priceBasis:'RAW',formulaVersion:'tech-v1',promptVersion:'test',providerModel:'test',facts:{AS_OF:'2026-10-20'}},paragraphs:[{kind:'overview',text:'已保存的分析段落',refs:['AS_OF']}]}]}
    }
    return Promise.resolve(new Response(JSON.stringify({code:'OK',data}),{headers:{'Content-Type':'application/json'}}))
   }
  }+')('+JSON.stringify(batchFixture)+')'})
  await call('Emulation.setDeviceMetricsOverride',{width:375,height:900,deviceScaleFactor:1,mobile:false})
  await call('Page.navigate',{url:'http://127.0.0.1:15173/?q='+encodeURIComponent(batchFixture?batchFixture.stock.slice(2):'中信')})
  await until(()=>run('[...document.querySelectorAll("a")].some(a=>a.textContent.trim()==="查看日线")'))
  const click=label=>run('[...document.querySelectorAll("a")].find(a=>a.textContent.trim()==='+JSON.stringify(label)+').click()')
  async function keyPress(key, windowsVirtualKeyCode){
   await call('Input.dispatchKeyEvent',{type:'rawKeyDown',key,code:key,windowsVirtualKeyCode})
   await call('Input.dispatchKeyEvent',{type:'keyUp',key,code:key,windowsVirtualKeyCode})
  }
  async function checkNarrowPage(){
   assert.equal(await run('innerWidth'),375)
   assert(await run('document.documentElement.scrollWidth<=innerWidth+1'),'Page overflows the narrow viewport')
  }
  if(batchFixture){
   const latest=batchFixture.date
   assert.equal(batchFixture.search.data.items[0].summary.versionId,batchFixture.daily.data.versionId)
   assert((await run('document.querySelector(".result-row small")?.textContent')).includes(latest))
   assert((await run('document.querySelector(".result-row strong")?.textContent')).includes('上海电力'))
   await click('查看日线')
   const stockPath=JSON.stringify('/market/'+batchFixture.stock)
   await until(()=>run('location.pathname==='+stockPath+'&&Boolean(document.querySelector(".market-chart canvas"))'))
   const cutoff=await run('Array.from(document.querySelectorAll(".market-meta dt")).find(dt=>dt.textContent==="行情截止日")?.nextElementSibling?.textContent')
   assert.equal(cutoff,latest)
   const dates=await run('[...document.querySelectorAll(".table-wrap tbody tr")].map(row=>row.cells[0].textContent.trim())')
   assert.deepEqual(dates,batchFixture.daily.data.bars.slice(-10).map(bar=>bar.date).reverse())
   assert.equal(dates.length,Math.min(10,batchFixture.daily.data.bars.length))
   assert.equal(await run('window.checkMutations'),0)
   await checkNarrowPage()
   console.log('Edge: isolated Tushare search date, daily chart, visible table rows and zero writes verified.')
   return
  }
  const listedDate="2026-10-23"
  assert((await run('document.querySelector(".result-row small")?.textContent')).includes(listedDate))
  await click('查看日线')
  await until(()=>run('location.pathname==="/market/SH600030"&&Boolean(document.querySelector(".market-chart canvas"))'))
  const analysisDate=await run('Array.from(document.querySelectorAll(".market-meta dt")).find(dt=>dt.textContent==="行情截止日")?.nextElementSibling?.textContent')
  assert.equal(analysisDate,listedDate)
  await click('← 返回行情')
  await until(()=>run('location.pathname==="/"&&Boolean(document.querySelector(".result-row"))'))
  await checkNarrowPage()
  await run('document.getElementById("stock-query").focus()')
  await keyPress('ArrowDown',40)
  await until(()=>run('(()=>{const selected=document.querySelector("#stock-query")?.getAttribute("aria-activedescendant"); return Boolean(selected&&document.getElementById(selected)?.textContent.includes("中信证券"))})()'))
  await keyPress('Enter',13)
  await until(()=>run('location.pathname==="/market/SH600030"&&Boolean(document.querySelector(".saved-result"))'))
  await click('设置预警')
  await until(()=>run('location.pathname==="/alerts"&&document.querySelector("input[aria-label=股票代码]")?.value==="SH600030"'))
  await click('← 返回行情分析')
  await until(()=>run('location.pathname==="/market/SH600030"&&Boolean(document.querySelector(".market-chart canvas"))'))
  await click('发起预测')
  await until(()=>run('location.pathname.endsWith("/predict")&&Boolean(document.querySelector(".market-check"))'))
  assert.match(await run('document.querySelector("main h1").textContent'),/SH600030/)
  await checkNarrowPage()
  assert.equal(await run('window.checkMutations'),0)
  await click('← 返回行情分析')
  await until(()=>run('location.pathname==="/market/SH600030"&&Boolean(document.querySelector(".market-chart canvas"))'))
  await click('← 返回行情')
  await until(()=>run('location.pathname==="/"&&document.querySelector("#stock-query")?.value==="中信"'))
  assert.equal(await run('window.checkMutations'),0)
  console.log('Edge fixture: 375px layout, keyboard search, prefilled alerts, prediction preparation, and search restoration passed without submitting a request.')
  await run('[...document.querySelectorAll("button")].find(b=>b.textContent.trim()==="加入自选").click()')
  await until(()=>run('document.querySelector(".watch-card")?.textContent.includes("后台正在准备日线")'))
  assert.equal(await run('[...document.querySelectorAll(".watch-card a")].some(link=>link.pathname.endsWith("/predict"))'),false)
  await click('我的自选')
  await until(()=>run('location.pathname==="/watchlist"&&document.querySelector(".watch-card")?.textContent.includes("后台正在准备日线")'))
  await run('window.fixtureReady=true; [...document.querySelectorAll("button")].find(b=>b.textContent.trim()==="刷新行情状态").click()')
  await until(()=>run('[...document.querySelectorAll(".watch-card a")].some(link=>link.pathname.endsWith("/predict"))'))
  await click('发起预测')
  await until(()=>run('location.pathname==="/market/SH600030/predict"&&Boolean(document.querySelector(".market-check"))'))
  assert.equal(await run('window.checkMutations'),1)
  console.log('Edge fixture: added stock, saw pending data, refreshed readiness, and entered the five-day form with no prediction submission.')
 } finally {
  socket?.close()
  edge.kill()
 }
}
main().catch(error=>{console.error(error);process.exitCode=1})
