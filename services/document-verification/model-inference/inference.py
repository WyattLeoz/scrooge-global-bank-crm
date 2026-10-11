"""Single-process SageMaker inference HTTP server."""
import asyncio
from contextlib import asynccontextmanager
import logging
import os
from pathlib import Path
import sys
import threading
from fastapi import FastAPI, HTTPException, Request, Response
from predictor import MAX_BYTES, Predictor

logger = logging.getLogger(__name__)
lock = threading.Lock()

@asynccontextmanager
async def lifespan(app):
    app.state.predictor = await asyncio.to_thread(
        Predictor, Path(os.environ.get("MODEL_DIR", "/opt/ml/model")), os.environ.get("DEVICE", "auto")
    )
    yield

app = FastAPI(lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)

@app.get("/ping")
@app.post("/ping")
async def ping():
    return Response(status_code=200 if getattr(app.state, "predictor", None) else 503)

@app.post("/invocations")
async def invoke(request: Request):
    content_type = request.headers.get("content-type", "").split(";", 1)[0]
    if content_type not in ("image/jpeg", "image/png"):
        raise HTTPException(415, "Expected JPEG or PNG bytes")
    data = bytearray()
    async for chunk in request.stream():
        if len(data) + len(chunk) > MAX_BYTES:
            raise HTTPException(413, "Image byte limit exceeded")
        data.extend(chunk)
    if not lock.acquire(blocking=False):
        raise HTTPException(429, "Inference capacity busy")
    # Release inside the thread: HTTP task cancellation must not permit overlapping GPU work.
    def predict():
        try:
            return app.state.predictor.predict(bytes(data), content_type)
        finally:
            lock.release()
    try:
        return await asyncio.to_thread(predict)
    except (ValueError, OSError):
        raise HTTPException(422, "Invalid image or model output") from None
    except Exception:
        logger.error("Inference failed")  # Never log document bytes or extracted data.
        raise HTTPException(500, "Inference failed") from None

if __name__ == "__main__":
    if sys.argv[1:] not in ([], ["serve"]):
        raise SystemExit("Only serve is supported")
    import uvicorn
    uvicorn.run(app, host="0.0.0.0", port=8080, workers=1, access_log=False,
                timeout_keep_alive=5, timeout_graceful_shutdown=25)
