import logging
from logging.handlers import RotatingFileHandler
from pathlib import Path
import re
import uuid
import uvicorn
from fastapi import FastAPI, HTTPException, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from fastapi.staticfiles import StaticFiles

from api.routes import router as api_v1_router
from config import settings


class _SecretRedactingFilter(logging.Filter):
    _PAT = re.compile(r"(?i)(authorization|bearer|token|api[_-]?key|password|secret)=([^\s,;]+)")

    def filter(self, record: logging.LogRecord) -> bool:
        if isinstance(record.msg, str):
            record.msg = self._PAT.sub(r"\1=[REDACTED]", record.msg)
        return True


def _configure_logging() -> logging.Logger:
    log_dir = Path(settings.output_dir) / "logs"
    log_dir.mkdir(parents=True, exist_ok=True)
    logger = logging.getLogger("glihub.ai")
    if not logger.handlers:
        logger.setLevel(logging.INFO)
        fmt = logging.Formatter("%(asctime)s [%(levelname)s] %(name)s - %(message)s")
        fh = RotatingFileHandler(log_dir / "ai-service.log", maxBytes=20 * 1024 * 1024, backupCount=5, encoding="utf-8")
        fh.setFormatter(fmt)
        fh.addFilter(_SecretRedactingFilter())
        sh = logging.StreamHandler()
        sh.setFormatter(fmt)
        sh.addFilter(_SecretRedactingFilter())
        logger.addHandler(fh)
        logger.addHandler(sh)
    return logger


ai_logger = _configure_logging()

app = FastAPI(
    title="GliHub 3.0 Modular AI-EHS Engine Service",
    description=(
        "GliHub 3.0 端云协同 7 层可插拔选装 AI 引擎："
        "mod-yolov5 / mod-yolo26 / mod-rfdetr / mod-yoloe / mod-vlm / mod-llm-rag / mod-ocr，"
        "支持无独显 CPU INT8 / Q4_K_M 低精度推理与 0 选装安全降级运行。"
    ),
    version="3.0.1-dev",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.middleware("http")
async def request_id_middleware(request: Request, call_next):
    rid = (request.headers.get("X-Request-Id") or "").strip() or uuid.uuid4().hex[:16]
    request.state.request_id = rid
    response = await call_next(request)
    response.headers["X-Request-Id"] = rid
    response.headers["X-Contract-Version"] = "3.0"
    return response


@app.exception_handler(HTTPException)
async def unified_http_exception_handler(request: Request, exc: HTTPException):
    rid = getattr(request.state, "request_id", None) or (request.headers.get("X-Request-Id") or "").strip()
    detail = exc.detail
    msg = detail if isinstance(detail, str) else str(detail)
    return JSONResponse(
        status_code=exc.status_code,
        content={"detail": detail, "code": exc.status_code, "msg": msg, "traceId": rid},
        headers={"X-Request-Id": rid, "X-Contract-Version": "3.0"},
    )

out_path = Path(settings.output_dir)
out_path.mkdir(parents=True, exist_ok=True)
app.mount("/outputs", StaticFiles(directory=str(out_path)), name="outputs")
app.include_router(api_v1_router)


@app.get("/")
async def root():
    return {
        "service": "GliHub 3.0 Modular AI-EHS Engine",
        "version": "3.0.0",
        "deploy_profile": settings.deploy_profile,
        "docs": "/docs",
        "health": "/api/v1/health",
        "plugins": "/api/v1/plugins",
    }


if __name__ == "__main__":
    uvicorn.run(
        "main:app",
        host=settings.ai_service_host,
        port=settings.ai_service_port,
        reload=False,
    )
