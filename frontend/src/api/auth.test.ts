import {beforeEach,afterEach,expect,it,vi} from 'vitest'
import {login,logout,resetCsrf,requestChallenge} from './auth'
const response=(data:unknown,status=200)=>new Response(JSON.stringify({code:'OK',data}),{status,headers:{'Content-Type':'application/json'}})
beforeEach(()=>resetCsrf());afterEach(()=>vi.unstubAllGlobals())
it('fetches csrf before writing and refreshes it after authentication changes',async()=>{
  const fetcher=vi.fn().mockResolvedValueOnce(response({token:'anonymous'})).mockResolvedValueOnce(response({userId:'id'}))
    .mockResolvedValueOnce(response({token:'authenticated'})).mockResolvedValueOnce(response(null)).mockResolvedValueOnce(response({token:'after-logout'}))
  vi.stubGlobal('fetch',fetcher)
  await login('member@example.com','Long-test-password-1');await logout()
  expect(fetcher.mock.calls.map(c=>c[0])).toEqual(['/api/v1/auth/csrf','/api/v1/auth/login','/api/v1/auth/csrf','/api/v1/auth/logout','/api/v1/auth/csrf'])
  expect(new Headers(fetcher.mock.calls[1]![1].headers).get('X-XSRF-TOKEN')).toBe('anonymous')
  expect(new Headers(fetcher.mock.calls[3]![1].headers).get('X-XSRF-TOKEN')).toBe('authenticated')
  expect(fetcher.mock.calls.every(c=>c[1].credentials==='include')).toBe(true)
  expect(localStorage.length).toBe(0)
})
it('never submits a write when csrf acquisition fails',async()=>{
  const fetcher=vi.fn().mockResolvedValue(new Response(JSON.stringify({code:'USER_SERVICE_UNAVAILABLE',message:'暂不可用'}),{status:503}))
  vi.stubGlobal('fetch',fetcher)
  await expect(requestChallenge('member@example.com')).rejects.toMatchObject({code:'USER_SERVICE_UNAVAILABLE'})
  expect(fetcher).toHaveBeenCalledTimes(1)
})
it('refreshes a stale csrf token and retries the same registration request once',async()=>{
 const fetcher=vi.fn().mockResolvedValueOnce(response({token:'old'}))
  .mockResolvedValueOnce(new Response(JSON.stringify({code:'ACCESS_DENIED',message:'拒绝'}),{status:403}))
  .mockResolvedValueOnce(response({token:'new'})).mockResolvedValueOnce(response({challengeId:'one'}))
 vi.stubGlobal('fetch',fetcher)
 await requestChallenge('member@example.com')
 expect(fetcher.mock.calls.map(c=>c[0])).toEqual(['/api/v1/auth/csrf','/api/v1/auth/registration-challenges','/api/v1/auth/csrf','/api/v1/auth/registration-challenges'])
 expect(fetcher.mock.calls[1]![1].body).toBe(fetcher.mock.calls[3]![1].body)
 expect(new Headers(fetcher.mock.calls[3]![1].headers).get('X-XSRF-TOKEN')).toBe('new')
})
it('signals expired protected identity but does not redirect for login failure',async()=>{
 const onExpired=vi.fn();window.addEventListener('aistock:auth-required',onExpired)
 try{
  const fetcher=vi.fn().mockResolvedValue(new Response(JSON.stringify({code:'AUTH_REQUIRED',message:'请登录'}),{status:401}))
  vi.stubGlobal('fetch',fetcher)
  const {me}=await import('./auth');await expect(me()).rejects.toMatchObject({code:'AUTH_REQUIRED'})
  expect(onExpired).toHaveBeenCalledTimes(1)
 }finally{window.removeEventListener('aistock:auth-required',onExpired)}
})
