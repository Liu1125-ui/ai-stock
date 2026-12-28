import {beforeEach,expect,it,vi} from 'vitest'
import {request} from './auth'
import {deletePosition,positionOperation,createPosition,preflightPositionImport,applyPositionImport,positionImportOperation} from './positions'
vi.mock('./auth',()=>({request:vi.fn()}))
beforeEach(()=>vi.resetAllMocks())
it('forwards delete body and preserves string revision',async()=>{const input={requestId:'req',expectedRevision:'1'};await deletePosition('position',input);expect(request).toHaveBeenCalledWith('/users/me/positions/position','DELETE',input)})
it('queries original receipt without changing it',async()=>{await positionOperation('req');expect(request).toHaveBeenCalledWith('/users/me/positions/operations/req')})
it('never converts amount strings to floating numbers',async()=>{const input={requestId:'req',instrumentId:'SH600030',quantity:'1',averageCost:'123.456789'};await createPosition(input);expect(request).toHaveBeenCalledWith('/users/me/positions','POST',input)})
it('preflights, applies and recovers an import through separate exact paths',async()=>{
 const csv='instrumentId,quantity,averageCost\nSH600030,1,20\n'
 await preflightPositionImport(csv)
 expect(request).toHaveBeenNthCalledWith(1,'/users/me/positions/imports/preflight','POST',{csv})
 const input={requestId:'request-1',expectedBookRevision:'3',csv}
 await applyPositionImport(input)
 expect(request).toHaveBeenNthCalledWith(2,'/users/me/positions/imports','POST',input)
 await positionImportOperation('request-1')
 expect(request).toHaveBeenNthCalledWith(3,'/users/me/positions/imports/operations/request-1')
})
