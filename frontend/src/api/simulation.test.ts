import {beforeEach,expect,it,vi} from 'vitest'
import {request} from './auth'
import {addSimulationTrades,cancelSimulationOrder,convertSimulationOrderToIntraday,getSimulationAccount,getSimulationArchive,getSimulationArchives,getSimulationImportOperation,getSimulationMarketHistory,getSimulationOrders,getSimulationTrades,importSimulationTrades,preflightSimulationImport,resetSimulationLedger,settleSimulationOrders,submitSimulationOrder,updateSimulationAccount,voidSimulationTrade} from './simulation'

vi.mock('./auth',()=>({request:vi.fn()}))

beforeEach(()=>{vi.resetAllMocks();vi.mocked(request).mockResolvedValue({} as never)})

it('uses the exact account and trade routes with expected methods and payloads',async()=>{
 await getSimulationAccount()
 expect(request).toHaveBeenCalledWith('/users/me/simulation-account')
 await updateSimulationAccount({initialCashFen:10000000,expectedRevision:1})
 expect(request).toHaveBeenCalledWith('/users/me/simulation-account','PUT',{initialCashFen:10000000,expectedRevision:1})
 await getSimulationTrades()
 expect(request).toHaveBeenCalledWith('/users/me/simulation-trades')
 const rows=[{date:'2026-12-01',id:'SH600030',qty:100,price:1000,fee:500}]
 await addSimulationTrades({requestId:'request-1',expected:0,rows})
 expect(request).toHaveBeenCalledWith('/users/me/simulation-trades','POST',{requestId:'request-1',expected:0,rows})
})
it('uses exact Stage 2 ledger, archive and CSV import routes',async()=>{
 await voidSimulationTrade('request-2',3)
 expect(request).toHaveBeenCalledWith('/users/me/simulation-trades/void','POST',{requestId:'request-2',seq:3})
 await resetSimulationLedger({requestId:'request-3',expectedRows:3,expectedAccountRevision:1})
 expect(request).toHaveBeenCalledWith('/users/me/simulation-ledger/reset','POST',{requestId:'request-3',expectedRows:3,expectedAccountRevision:1})
 await getSimulationArchives()
 expect(request).toHaveBeenCalledWith('/users/me/simulation-archives')
 await getSimulationArchive('archive-1')
 expect(request).toHaveBeenCalledWith('/users/me/simulation-archives/archive-1')
 await preflightSimulationImport('csv')
 expect(request).toHaveBeenCalledWith('/users/me/simulation-trades/imports/preflight','POST',{csv:'csv'})
 await importSimulationTrades({requestId:'request-4',expectedRows:0,expectedAccountRevision:1,csv:'csv'})
 expect(request).toHaveBeenCalledWith('/users/me/simulation-trades/imports','POST',{requestId:'request-4',expectedRows:0,expectedAccountRevision:1,csv:'csv'})
 await getSimulationImportOperation('request-4')
 expect(request).toHaveBeenCalledWith('/users/me/simulation-trades/imports/operations/request-4')
 await getSimulationMarketHistory()
 expect(request).toHaveBeenCalledWith('/users/me/simulation-market-history')
})
it('uses exact simulation order routes with expected methods and payloads',async()=>{
 await getSimulationOrders()
 expect(request).toHaveBeenCalledWith('/users/me/simulation-orders')
 const input={orderId:'order-1',instrumentId:'SH600030',side:1,qty:100,limitPriceFen:1050}
 await submitSimulationOrder(input)
 expect(request).toHaveBeenCalledWith('/users/me/simulation-orders','POST',input)
 await cancelSimulationOrder('order-1')
 expect(request).toHaveBeenCalledWith('/users/me/simulation-orders/cancel','POST',{orderId:'order-1'})
 await convertSimulationOrderToIntraday('order-1')
 expect(request).toHaveBeenCalledWith('/users/me/simulation-orders/convert-intraday','POST',{orderId:'order-1'})
 await settleSimulationOrders()
 expect(request).toHaveBeenCalledWith('/users/me/simulation-orders/settle','POST',{})
})
