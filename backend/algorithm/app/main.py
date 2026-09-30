import os
import secrets
from fastapi import FastAPI, HTTPException, Header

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
