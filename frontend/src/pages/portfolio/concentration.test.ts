import {expect,it} from 'vitest'
import {concentration} from './concentration'
import type {PortfolioAnalysis} from '../../api/portfolioAnalyses'
const data={state:'COMPLETE',positionCount:4,valuedCount:4,lines:[1,2,3,4].map(n=>({instrumentId:String(n),marketValue:String(n)}))} as PortfolioAnalysis
it('ranks saved amounts without changing original order',()=>{
 expect(concentration(data)).toMatchObject({first:'4',largest:40,top:90})
 expect(data.lines[0]?.instrumentId).toBe('1')
})
it('excludes partial, mixed-date and empty totals',()=>{
 expect(concentration({...data,state:'PARTIAL'})).toBeNull()
 expect(concentration({...data,mixedDates:true})).toBeNull()
 expect(concentration({...data,lines:[]})).toBeNull()
})
