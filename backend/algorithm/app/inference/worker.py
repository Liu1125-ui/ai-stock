"""One bounded model inspection/inference process; no publication authority."""
import json,os,sys,time

def main():
    start=time.monotonic()
    try:
        from .engine import InferenceEngine
        from .artifacts import ArtifactStore
        body=json.loads(sys.stdin.read(1048577))
        root=os.environ['MODEL_ARTIFACT_ROOT']
        if 'window' in body:
            result=InferenceEngine(root).validate(body['artifactId'],body['manifestHash'],body['window'])
        else:
            data,_,_,_=ArtifactStore(root).load(body['artifactId'],body['manifestHash'])
            result={'inspectionOnly':True,'artifactId':body['artifactId'],'manifestHash':body['manifestHash'],'checkpointHash':data['checkpointHash'],'manifest':data}
        output={'state':'AVAILABLE','result':result,'elapsedMillis':round((time.monotonic()-start)*1000)}
    except Exception as error:
        output={'state':getattr(error,'code','MODEL_VALIDATION_FAILED'),'result':None}
    print('AISTOCK_MODEL:'+json.dumps(output,separators=(',',':'),allow_nan=False))
if __name__=='__main__':main()
