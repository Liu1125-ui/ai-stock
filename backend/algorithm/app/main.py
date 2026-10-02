import os
import secrets
import threading
_COLLECT_SLOT = threading.BoundedSemaphore(1)
from fastapi import FastAPI, HTTPException, Header

from app.market.contracts import CollectRequest

app = FastAPI(title="AI Stock Algorithm", version="0.1.0")


@app.get("/health")
def health():
    return {"status": "UP", "inference": "UNAVAILABLE"}


@app.post("/internal/v1/infer")
def infer(x_service_token: str | None = Header(default=None)):
    configured = os.environ.get("SERVICE_TOKEN", "")
    if not configured:
        raise HTTPException(status_code=503, detail="INTERNAL_AUTH_NOT_CONFIGURED")
    if not secrets.compare_digest((x_service_token or "").encode(), configured.encode()):
        raise HTTPException(status_code=401, detail="INTERNAL_AUTH_REQUIRED")
    raise HTTPException(status_code=503, detail="PUBLISHED_MODEL_NOT_CONFIGURED")


@app.post("/internal/v1/market/collect")
def collect_market(body: "CollectRequest", x_service_token: str | None = Header(default=None)):
    import json
    import subprocess
    import sys
    from app.market.contracts import CollectRequest
    configured = os.environ.get("SERVICE_TOKEN", "")
    if not configured:
        raise HTTPException(status_code=503, detail="INTERNAL_AUTH_NOT_CONFIGURED")
    if not secrets.compare_digest((x_service_token or "").encode(), configured.encode()):
        raise HTTPException(status_code=401, detail="INTERNAL_AUTH_REQUIRED")
    if not _COLLECT_SLOT.acquire(blocking=False):
        return {"operationId":body.operationId,"state":"SOURCE_BUSY","candidate":None,"errorCode":"SOURCE_BUSY","retryAt":None}
    try:
        output = subprocess.run([sys.executable, "-m", "app.market.worker"],
            input=json.dumps(body.model_dump()), text=True, capture_output=True, timeout=25, check=False)
        if output.returncode != 0:
            raise ValueError("worker failed")
        matches = [line for line in output.stdout.splitlines() if line.startswith("AISTOCK_CANDIDATE:")]
        if len(matches) != 1:
            raise ValueError("worker result missing")
        return json.loads(matches[0].split(":", 1)[1])
    except subprocess.TimeoutExpired:
        return {"operationId":body.operationId,"state":"SOURCE_TIMEOUT","candidate":None,"errorCode":"SOURCE_TIMEOUT","retryAt":None}
    except (ValueError, OSError):
        return {"operationId":body.operationId,"state":"SOURCE_INVALID","candidate":None,"errorCode":"SOURCE_INVALID","retryAt":None}
    finally:
        _COLLECT_SLOT.release()
