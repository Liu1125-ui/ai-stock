"""One bounded inference process, credentials never serialized."""
import json,os,sys,time

def main():
    start=time.monotonic()
    try:
        from .engine import InferenceEngine
        from .artifacts import InferenceError
        body=json.loads(sys.stdin.read(1048577))
        result=InferenceEngine(os.environ['MODEL_ARTIFACT_ROOT']).validate(body['artifactId'],body['manifestHash'],body['window'])
        output={'state':'AVAILABLE','result':result,'elapsedMillis':round((time.monotonic()-start)*1000)}
    except Exception as error:
        code=getattr(error,'code','MODEL_VALIDATION_FAILED')
        output={'state':code,'result':None}
    print('AISTOCK_MODEL:'+json.dumps(output,separators=(',',':'),allow_nan=False))
if __name__=='__main__':main()
