import {expect,it} from 'vitest'
import {mount} from '@vue/test-utils'
import WatchlistCards from './WatchlistCards.vue'
const items=[{instrumentId:'SH600030',createdAt:'2026-10-02T12:00:00Z'}]
const base={instrumentId:'SH600030',state:'AVAILABLE' as const,versionId:'version',provider:'baostock',priceBasis:'RAW' as const,lastTradeDate:'2026-09-30',close:'25.86',freshness:'FRESH' as const,lastUpdateError:null}
const global={stubs:{RouterLink:{template:'<a><slot /></a>'},ElButton:{template:'<button><slot /></button>'}}}
it('uses verified server metadata for watchlist names',()=>{
 const quote={...base,displayName:'中信证券',displayNameVerified:true,listingStatus:'ACTIVE'}
 const wrapper=mount(WatchlistCards,{props:{items,summaries:{SH600030:quote}},global})
 try{expect(wrapper.text()).toContain('中信证券');expect(wrapper.text()).toContain('名称已核验');expect(wrapper.text()).not.toContain('名称待核验')}finally{wrapper.unmount()}
})
it('keeps an explicit unverified label when metadata is unavailable',()=>{
 const wrapper=mount(WatchlistCards,{props:{items,summaries:{}},global})
 try{expect(wrapper.text()).toContain('SH600030');expect(wrapper.text()).toContain('名称待核验');expect(wrapper.text()).not.toContain('名称已核验')}finally{wrapper.unmount()}
})
