import {it,expect,vi,beforeEach} from 'vitest'
import * as api from './watchlist'
import {request} from './auth'
vi.mock('./auth',()=>({request:vi.fn(()=>Promise.resolve(null))}))
beforeEach(()=>vi.mocked(request).mockClear())
it('wraps watchlist group, pin and note endpoints with documented bodies',async()=>{
 await api.watchlistGroups()
 expect(request).toHaveBeenLastCalledWith('/users/me/watchlist-groups')
 await api.updateWatchlistGroup({ids:['SH600030'],group:'核心',add:true})
 expect(request).toHaveBeenLastCalledWith('/users/me/watchlist-groups/members','POST',{ids:['SH600030'],group:'核心',add:true})
 await api.deleteWatchlistGroup('核心')
 expect(request).toHaveBeenLastCalledWith('/users/me/watchlist-groups/delete','POST',{group:'核心'})
 await api.updateWatchlistPins([{id:'SH600030',pin:true}])
 expect(request).toHaveBeenLastCalledWith('/users/me/watchlist-labels','POST',[{id:'SH600030',pin:true}])
 await api.watchlistNotes('SH600030')
 expect(request).toHaveBeenLastCalledWith('/users/me/watchlist-notes/SH600030')
 const input={noteId:'n1',instrumentId:'SH600030',body:'笔记',predictionId:'p1'}
 await api.addWatchlistNote(input)
 expect(request).toHaveBeenLastCalledWith('/users/me/watchlist-notes','POST',input)
})
