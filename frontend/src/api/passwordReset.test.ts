import {afterEach,beforeEach,expect,it,vi} from 'vitest'
import {confirmPasswordReset,requestPasswordReset,resetCsrf} from './auth'

const response=(data:unknown)=>new Response(JSON.stringify({code:'OK',data}),{status:200,headers:{'Content-Type':'application/json'}})
beforeEach(()=>resetCsrf())
afterEach(()=>vi.unstubAllGlobals())

it('posts reset requests and clears the authenticated request context after confirmation',async()=>{
 const fetcher=vi.fn()
  .mockResolvedValueOnce(response({token:'csrf'}))
  .mockResolvedValueOnce(response({challengeId:'challenge-one',expiresAt:'2026-12-16T00:10:00Z',resendAfter:'2026-12-16T00:01:00Z'}))
  .mockResolvedValueOnce(response(null))
  .mockResolvedValueOnce(response({token:'next-csrf'}))
  .mockResolvedValueOnce(response({challengeId:'challenge-two',expiresAt:'2026-12-16T00:10:00Z',resendAfter:'2026-12-16T00:01:00Z'}))
 vi.stubGlobal('fetch',fetcher)
 await requestPasswordReset('member@example.com')
 await confirmPasswordReset('challenge-one','123456','Long-test-password-1')
 await requestPasswordReset('second@example.com')
 expect(fetcher.mock.calls.map(call=>call[0])).toEqual([
  '/api/v1/auth/csrf',
  '/api/v1/auth/password-reset-challenges',
  '/api/v1/auth/password-reset',
  '/api/v1/auth/csrf',
  '/api/v1/auth/password-reset-challenges',
 ])
 expect(fetcher.mock.calls[1]![1].body).toBe(JSON.stringify({email:'member@example.com'}))
 expect(fetcher.mock.calls[2]![1].body).toBe(JSON.stringify({challengeId:'challenge-one',code:'123456',password:'Long-test-password-1'}))
})
