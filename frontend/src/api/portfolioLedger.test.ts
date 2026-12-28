import {beforeEach,expect,it,vi} from 'vitest'
import {request} from './auth'
import {appendPortfolioTransaction,openPortfolioLedger,portfolioAnalytics,portfolioLedger,portfolioTransactions,portfolioValuations,savePortfolioValuation} from './portfolioLedger'

vi.mock('./auth',()=>({request:vi.fn()}))

beforeEach(()=>{vi.resetAllMocks();vi.mocked(request).mockResolvedValue({} as never)})

it('uses exact ledger, transaction, valuation and analytics routes',async()=>{
 await portfolioLedger()
 expect(request).toHaveBeenCalledWith('/users/me/portfolio-ledger')
 await portfolioTransactions()
 expect(request).toHaveBeenCalledWith('/users/me/portfolio-ledger/transactions')
 await openPortfolioLedger('2026-09-01')
 expect(request).toHaveBeenCalledWith('/users/me/portfolio-ledger/open','POST',{startDate:'2026-09-01'})
 const input={txId:'22222222-2222-2222-2222-222222222222',type:'BUY' as const,instrumentId:'SH600030',tradeDate:'2026-09-02',quantity:100,price:'10.00',fee:'5.00',note:''}
 await appendPortfolioTransaction(input)
 expect(request).toHaveBeenCalledWith('/users/me/portfolio-ledger/transactions','POST',input)
 await portfolioValuations()
 expect(request).toHaveBeenCalledWith('/users/me/portfolio-valuations')
 await savePortfolioValuation()
 expect(request).toHaveBeenCalledWith('/users/me/portfolio-valuations','POST',{})
 await savePortfolioValuation('2026-09-07')
 expect(request).toHaveBeenCalledWith('/users/me/portfolio-valuations','POST',{date:'2026-09-07'})
 await portfolioAnalytics()
 expect(request).toHaveBeenCalledWith('/users/me/portfolio-analytics')
})
