import {request} from './auth'
export interface AnalysisInput {operationId:string;instrumentId:string;from:string;to:string;marketVersionId:string}
export interface AnalysisAttempt {operationId:string;state:'RUNNING'|'SUCCEEDED'|'FAILED';analysisId:string|null;contextHash:string;errorCode:string|null;leaseUntil:string;expired?:boolean;instrumentId?:string;marketVersionId?:string;from?:string;to?:string}
export interface AnalysisResult {analysisId:string;createdAt:string;contextHash:string;context:{instrumentId:string;marketVersionId:string;from:string;to:string;provider:string;priceBasis:string;formulaVersion:string;promptVersion:string;providerModel:string;facts:Record<string,string>};paragraphs:{kind:string;text:string;refs:string[]}[]}
export interface AnalysisList {configured:boolean;items:AnalysisResult[];total:number;page:number;latestAttempt:AnalysisAttempt|null}
export const analyses=(id:string,from:string,to:string,page=1)=>request<AnalysisList>('/stock-analyses?'+new URLSearchParams({instrumentId:id,from,to,page:String(page)}))
export const generateAnalysis=(input:AnalysisInput)=>request<AnalysisAttempt>('/stock-analyses','POST',input)
