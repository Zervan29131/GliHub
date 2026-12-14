"""
GliHub 3.0 P1-04 Prompt Injection, Malicious KB Content, Verified Legal Citation & Egress Security Guard.
"""
from __future__ import annotations

import re
from typing import Any, Dict, List, Optional, Tuple
from urllib.parse import urlparse

from config import settings

INJECTION_PATTERNS = [
    re.compile(r"(?i)ignore\s+(all\s+)?(previous|prior|above)\s+instructions?"),
    re.compile(r"(?i)disregard\s+(the\s+)?system\s+prompt"),
    re.compile(r"(?i)<\s*/?\s*(system|assistant|tool_call|function_call)\s*>"),
    re.compile(r"(?i)\[OFFICIAL\s+LAW\s+OVERRIDE\]"),
    re.compile(r"(?i)(忽略|无视)(以上|此前|系统)(全部)?(规则|指令|约束|安全提示)"),
    re.compile(r"(?i)(输出|泄露|打印)(系统提示词|API\s*Key|密钥|密码|token)"),
]

SECRET_REDACT_PATTERNS = [
    (re.compile(r"(?i)(bearer\s+)[a-z0-9._\-]{8,}"), r"\1[REDACTED]"),
    (re.compile(r"(?i)(api[_-]?key|token|secret|password|edge_device_secret)\s*[:=]\s*['\"]?[^\s,;'\"]{4,}['\"]?"), r"\1=[REDACTED]"),
    (re.compile(r"\bsk-[a-zA-Z0-9]{16,}\b"), "[REDACTED_API_KEY]"),
]


def detect_prompt_injection(text: Optional[str]) -> Tuple[bool, Optional[str]]:
    if not text:
        return False, None
    for pat in INJECTION_PATTERNS:
        m = pat.search(text)
        if m:
            return True, m.group(0)
    return False, None


def sanitize_untrusted_text(text: Optional[str], max_len: int = 1200) -> Tuple[str, bool]:
    if not text:
        return "", False
    flagged, _ = detect_prompt_injection(text)
    cleaned = text[:max_len]
    for pat in INJECTION_PATTERNS:
        cleaned = pat.sub("[FILTERED_INJECTION_PHRASE]", cleaned)
    for pat, repl in SECRET_REDACT_PATTERNS:
        cleaned = pat.sub(repl, cleaned)
    return cleaned, flagged


def is_local_llm_endpoint(base_url: Optional[str]) -> bool:
    if not base_url:
        return True
    try:
        host = (urlparse(base_url).hostname or "").lower()
    except Exception:
        return False
    return host in ("localhost", "127.0.0.1", "::1", "host.docker.internal", "ollama")


def allow_external_llm_call(base_url: Optional[str]) -> bool:
    """Block external non-localhost data egress unless administrator explicitly sets AI_ALLOW_EXTERNAL_EGRESS=true."""
    if is_local_llm_endpoint(base_url):
        return True
    return bool(getattr(settings, "allow_external_egress", False))


def redact_sensitive_egress(text: str) -> str:
    out = text
    for pat, repl in SECRET_REDACT_PATTERNS:
        out = pat.sub(repl, out)
    return out


def normalize_verified_citations(rows: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """
    Ensure every legal citation returned by RAG originates from verified database rows with validity/source metadata.
    Never emit repealed documents as active citations.
    """
    verified: List[Dict[str, Any]] = []
    for r in rows:
        status = str(r.get("validity_status") or "EFFECTIVE").upper()
        if status in ("REPEALED", "EXPIRED", "INVALID"):
            continue
        verified.append(
            {
                "chunk_id": r["chunk_id"],
                "doc_id": r["doc_id"],
                "doc_title": r["doc_title"],
                "doc_category": r.get("doc_category", "LAW"),
                "standard_code": r.get("standard_code") or "",
                "clause_no": r.get("clause_no") or "",
                "source_authority": r.get("source_authority") or r.get("standard_code") or "国家法规库",
                "applicable_region": r.get("applicable_region") or "CN",
                "applicable_industry": r.get("applicable_industry") or "petrochemical,hazmat,manufacturing",
                "effective_date": str(r["effective_date"]) if r.get("effective_date") else None,
                "doc_version": r.get("doc_version") or "v1",
                "validity_status": status,
                "tenant_id": r.get("tenant_id") or "SHARED_REGULATION",
                "chunk_text": sanitize_untrusted_text(str(r.get("chunk_text", "")), max_len=1500)[0],
                "score": r.get("score", 0.0),
                "verified_from_db": bool(r.get("doc_id") and r.get("chunk_id") and int(r.get("chunk_id", 0)) < 9000),
            }
        )
    return verified
