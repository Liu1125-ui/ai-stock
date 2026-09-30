from fastapi import FastAPI, HTTPException

app = FastAPI(title="AI Stock Algorithm", version="0.1.0")


@app.get("/health")
def health():
    return {"status": "UP", "inference": "UNAVAILABLE"}


@app.post("/internal/v1/infer")
def infer():
    raise HTTPException(status_code=503, detail="PUBLISHED_MODEL_NOT_CONFIGURED")
