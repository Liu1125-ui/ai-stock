import {request} from './auth'

export interface ScreeningPlan{planId:string;name:string;rules:string[];modelOnly:boolean;createdAt:string;updatedAt:string}
export interface ScreeningHit{id:string;name:string;rules:string[]}
export interface ScreeningRunSummary{runId:string;planId:string|null;planName:string;rules:string[];modelOnly:boolean;tradeDate:string;scanned:number;participated:number;missing:number;failed:number;hitCount:number;createdAt:string}
export interface ScreeningRunDetail{run:ScreeningRunSummary;hits:ScreeningHit[]}
export interface ScreeningComparison{
 from:ScreeningRunSummary;to:ScreeningRunSummary;conditionChanged:boolean;dateChanged:boolean;
 hitDiff:{added:string[];removed:string[];kept:string[];addedCount:number;removedCount:number;keptCount:number};
 missingDiff:{fromMissing:number;toMissing:number;delta:number;fromParticipated:number;toParticipated:number}
}
export interface SavePlanInput{planId?:string|null;name:string;rules:string[];modelOnly?:boolean}
export interface SaveRunInput{
 runId:string;planId?:string|null;planName?:string|null;rules:string[];modelOnly?:boolean;
 tradeDate:string;scanned:number;participated:number;missing:number;failed?:number;
 hits:{id:string;name:string;rules:string[]}[]
}
export const screeningPlans=()=>request<ScreeningPlan[]>('/users/me/screening-plans')
export const saveScreeningPlan=(input:SavePlanInput)=>request<ScreeningPlan>('/users/me/screening-plans','POST',input)
export const copyScreeningPlan=(planId:string,name:string)=>request<ScreeningPlan>('/users/me/screening-plans/copy','POST',{planId,name})
export const deleteScreeningPlan=(planId:string)=>request<null>(`/users/me/screening-plans/${encodeURIComponent(planId)}`,'DELETE')
export const saveScreeningRun=(input:SaveRunInput)=>request<ScreeningRunDetail>('/users/me/screening-runs','POST',input)
export const screeningRuns=(planId?:string|null,limit?:number)=>request<ScreeningRunSummary[]>('/users/me/screening-runs/list','POST',{
 ...(planId?{planId}:{}),...(limit?{limit}:{})
})
export const screeningRun=(runId:string)=>request<ScreeningRunDetail>(`/users/me/screening-runs/${encodeURIComponent(runId)}`)
export const compareScreeningRuns=(from:string,to:string)=>request<ScreeningComparison>(`/users/me/screening-runs/${encodeURIComponent(from)}/compare/${encodeURIComponent(to)}`)
