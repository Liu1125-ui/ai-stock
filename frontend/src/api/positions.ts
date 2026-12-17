import {request} from './auth'
export interface PositionView{positionId:string;instrumentId:string;quantity:string;averageCost:string;revision:string;createdAt:string;updatedAt:string}
export interface PositionBook{bookRevision:string;items:PositionView[]}
export interface PositionReceipt{requestId:string;action:string;state:string;httpStatus:number;code:string;message:string;positionId:string|null;bookRevision:string;position:PositionView|null}
export interface CreatePosition{requestId:string;instrumentId:string;quantity:string;averageCost:string}
export interface UpdatePosition{requestId:string;expectedRevision:string;quantity:string;averageCost:string}
export interface DeletePosition{requestId:string;expectedRevision:string}
export type PositionImportAction='CREATE'|'UPDATE'|'UNCHANGED'|'INVALID'
export interface PositionImportRow{line:number;instrumentId:string;displayName:string|null;quantity:string;averageCost:string;action:PositionImportAction;currentQuantity:string|null;currentAverageCost:string|null;errors:string[]}
export interface PositionImportRetained{instrumentId:string;quantity:string;averageCost:string}
export interface PositionImportPreview{bookRevision:string;valid:boolean;errors:string[];rows:PositionImportRow[];retained:PositionImportRetained[];createCount:number;updateCount:number;unchangedCount:number;retainedCount:number}
export interface PositionImportReceipt{requestId:string;state:'IMPORTED'|'UNCHANGED';message:string;expectedBookRevision:string;previousBookRevision:string;bookRevision:string;createdCount:number;updatedCount:number;unchangedCount:number;retainedCount:number;createdAt:string}
export interface ApplyPositionImport{requestId:string;expectedBookRevision:string;csv:string}
const path='/users/me/positions'
export const listPositions=()=>request<PositionBook>(path)
export const createPosition=(input:CreatePosition)=>request<PositionReceipt>(path,'POST',input)
export const updatePosition=(id:string,input:UpdatePosition)=>request<PositionReceipt>(path+'/'+encodeURIComponent(id),'PUT',input)
export const deletePosition=(id:string,input:DeletePosition)=>request<PositionReceipt>(path+'/'+encodeURIComponent(id),'DELETE',input)
export const positionOperation=(id:string)=>request<PositionReceipt>(path+'/operations/'+encodeURIComponent(id))
export const preflightPositionImport=(csv:string)=>request<PositionImportPreview>(path+'/imports/preflight','POST',{csv})
export const applyPositionImport=(input:ApplyPositionImport)=>request<PositionImportReceipt>(path+'/imports','POST',input)
export const positionImportOperation=(id:string)=>request<PositionImportReceipt>(path+'/imports/operations/'+encodeURIComponent(id))
