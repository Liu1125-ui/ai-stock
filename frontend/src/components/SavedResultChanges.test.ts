import {mount} from '@vue/test-utils'
import {expect,it} from 'vitest'
import SavedResultChanges from './SavedResultChanges.vue'
import {portfolioChanges,type ChangeSnapshot} from './savedResultChanges'
import type {PortfolioAnalysis} from '../api/portfolioAnalyses'

const start:ChangeSnapshot={
 id:'old',createdAt:'2026-10-01',metricBasis:'common',fields:[
  {key:'quantity',group:'持仓调整',label:'股数',value:'100'},
  {key:'price',group:'行情依据',label:'收盘价',value:'20'},
  {key:'profit',group:'结果数值',label:'盈亏',value:'200'},
 ],
}

it('groups distinct sources of change and suppresses numeric results for mismatched bases',async()=>{
 const next={...start,id:'new',createdAt:'2026-10-02',metricBasis:'other',fields:[
  {...start.fields[0]!,value:'120'},
  {...start.fields[1]!,value:'25'},
  {...start.fields[2]!,value:'300'},
 ]}
 const wrapper=mount(SavedResultChanges,{props:{owner:'first',snapshot:start}})
 await wrapper.get('[data-pin-result]').trigger('click')
 await wrapper.setProps({snapshot:next})
 expect(wrapper.text()).toContain('持仓调整')
 expect(wrapper.text()).toContain('行情依据')
 expect(wrapper.text()).toContain('计算口径或覆盖范围不同')
 expect(wrapper.text()).not.toContain('300')
 await wrapper.setProps({snapshot:{...next,metricBasis:'common'}})
 expect(wrapper.text()).toContain('盈亏')
 expect(wrapper.text()).toContain('300')
 await wrapper.setProps({owner:'second'})
 expect(wrapper.text()).not.toContain('持仓调整')
 wrapper.unmount()
})

it('formats timestamps in Beijing time, shortens UUIDs, and separates different holding sets',async()=>{
 const baseLine={positionId:'p1',instrumentId:'SH600030',quantity:'100',averageCost:'20.00',positionRevision:'1',quote:{instrumentId:'SH600030',status:'AVAILABLE' as const,reason:null,close:'25.00',priceDate:'2026-12-21',versionId:'22c92cb7-6635-4693-b016-85bcd76935d5',contentHash:'b'.repeat(64),provider:'baostock',priceBasis:'RAW',freshness:'FRESH' as const,calendarVersionId:null,calendarHash:null,checkedThrough:null,retainedPrice:false},costAmount:'2000.00',marketValue:'2500.00',floatingProfit:'500.00',returnPercent:'25.00',weightPercent:'100.00',concentrationTriggered:true}
 const snapA:PortfolioAnalysis={analysisId:'11111111-2222-3333-4444-555555555555',createdAt:'2026-12-22T06:14:44.383328393Z',formulaVersion:'portfolio-valuation-v1',bookRevision:'2',asOfDate:'2026-12-21',capturedAt:'2026-12-22T06:14:44.383328393Z',state:'COMPLETE',freshness:'FRESH',mixedDates:false,positionCount:1,valuedCount:1,concentrationThresholdPercent:'50',sourceHash:'a'.repeat(64),subtotal:{costAmount:'2000.00',marketValue:'2500.00',floatingProfit:'500.00',returnPercent:'25.00'},totals:{costAmount:'2000.00',marketValue:'2500.00',floatingProfit:'500.00',returnPercent:'25.00'},lines:[baseLine]}
 const snapB:PortfolioAnalysis={...snapA,analysisId:'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee',createdAt:'2026-12-22T06:20:00Z',positionCount:2,valuedCount:2,lines:[baseLine,{...baseLine,positionId:'p2',instrumentId:'SH600276'}]}
 const names=new Map([['SH600030','中信证券']])
 const changeA=portfolioChanges(snapA,names)!
 const changeB=portfolioChanges(snapB,names)!
 expect(changeA.metricBasis).not.toBe(changeB.metricBasis)
 expect(changeA.fields.some(f=>f.label==='中信证券（SH600030） 股数')).toBe(true)
 const quoteField=changeA.fields.find(f=>f.key==='quote:SH600030')!
 expect(quoteField.value).not.toContain('22c92cb7-6635-4693-b016-85bcd76935d5')
 expect(quoteField.value).toContain('22c92cb7…')
 const wrapper=mount(SavedResultChanges,{props:{owner:'first',snapshot:changeA}})
 await wrapper.get('[data-pin-result]').trigger('click')
 await wrapper.setProps({snapshot:changeB})
 expect(wrapper.text()).toContain('2026年12月22日 14:14')
 expect(wrapper.text()).toContain('11111111…')
 expect(wrapper.text()).not.toContain('2026-12-22T06:14:44.383328393Z')
 expect(wrapper.text()).not.toContain('11111111-2222-3333-4444-555555555555')
 expect(wrapper.text()).toContain('计算口径或覆盖范围不同')
 wrapper.unmount()
})
