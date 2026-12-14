#!/usr/bin/env python3
"""
Deterministic OpenAPI 3.1 -> TypeScript contract generator (`frontend/src/types/openapi.generated.ts`).
Reads the SpringDoc `/v3/api-docs` JSON exported by `ContractAndJsonUnificationTest` and produces
zero-`any`, strictly-typed interfaces & operation maps. Supports `--check` for CI drift detection.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
from typing import Any, Dict, List


def _safe_ident(name: str) -> str:
    cleaned = re.sub(r"[^A-Za-z0-9_]", "_", name)
    if cleaned and cleaned[0].isdigit():
        cleaned = f"_{cleaned}"
    return cleaned or "UnnamedSchema"


def _schema_to_ts(schema: Any, indent: int = 2) -> str:
    if not isinstance(schema, dict):
        return "unknown"
    if "$ref" in schema:
        ref = str(schema["$ref"]).rsplit("/", 1)[-1]
        return f"OpenApiSchemas['{_safe_ident(ref)}']"
    for comb_key, op in (("oneOf", " | "), ("anyOf", " | "), ("allOf", " & ")):
        if comb_key in schema and isinstance(schema[comb_key], list):
            parts = [_schema_to_ts(s, indent) for s in schema[comb_key]]
            return f"({op.join(parts)})" if parts else "unknown"

    raw_type = schema.get("type")
    if isinstance(raw_type, list):
        mapped = [_schema_to_ts({**schema, "type": t}, indent) for t in raw_type]
        return " | ".join(dict.fromkeys(mapped))

    if raw_type == "null":
        return "null"
    if raw_type in ("integer", "number"):
        fmt = schema.get("format", "")
        # Backend SafeJsLongSerializer stringifies > 2^53-1 integers across the JSON boundary
        if raw_type == "integer" and fmt == "int64":
            return "number | string"
        return "number"
    if raw_type == "boolean":
        return "boolean"
    if raw_type == "string":
        if isinstance(schema.get("enum"), list):
            return " | ".join(json.dumps(v) for v in schema["enum"])
        return "string"
    if raw_type == "array":
        items = schema.get("items")
        inner = _schema_to_ts(items, indent)
        if " | " in inner or " & " in inner:
            return f"Array<{inner}>"
        return f"{inner}[]"
    if raw_type == "object" or "properties" in schema or "additionalProperties" in schema:
        props = schema.get("properties")
        req = set(schema.get("required") or [])
        if isinstance(props, dict) and props:
            pad = " " * (indent + 2)
            close_pad = " " * indent
            lines = ["{"]
            for k, v in sorted(props.items()):
                opt = "" if k in req else "?"
                prop_key = json.dumps(k) if not re.match(r"^[A-Za-z_$][A-Za-z0-9_$]*$", k) else k
                lines.append(f"{pad}{prop_key}{opt}: {_schema_to_ts(v, indent + 2)};")
            lines.append(f"{close_pad}}}")
            return "\n".join(lines)
        addl = schema.get("additionalProperties")
        if isinstance(addl, dict):
            return f"Record<string, {_schema_to_ts(addl, indent)}>"
        return "Record<string, unknown>"
    return "unknown"


def _extract_response_ts(op: Dict[str, Any]) -> str:
    responses = op.get("responses") or {}
    ok = responses.get("200") or responses.get("201") or next(iter(responses.values()), None)
    if not isinstance(ok, dict):
        return "unknown"
    content = ok.get("content") or {}
    for mt in ("application/json", "*/*", "text/event-stream"):
        if mt in content and isinstance(content[mt], dict):
            return _schema_to_ts(content[mt].get("schema"), indent=4)
    return "unknown"


def _extract_request_ts(op: Dict[str, Any]) -> str:
    rb = op.get("requestBody")
    if not isinstance(rb, dict):
        return "undefined"
    content = rb.get("content") or {}
    for mt in ("application/json", "multipart/form-data", "*/*"):
        if mt in content and isinstance(content[mt], dict):
            return _schema_to_ts(content[mt].get("schema"), indent=4)
    return "Record<string, unknown>"


def generate_ts(spec: Dict[str, Any]) -> str:
    info = spec.get("info") or {}
    schemas = (spec.get("components") or {}).get("schemas") or {}
    paths = spec.get("paths") or {}

    lines: List[str] = [
        "/* eslint-disable */",
        "/**",
        " * AUTO-GENERATED FROM docs/contracts/openapi-v3.json",
        f" * Title: {info.get('title', 'GliHub API')} | OpenAPI: {spec.get('openapi', '3.1.0')} | Version: {info.get('version', '3.0.0')}",
        " * Re-generate via: `npm run gen:api-types` (inside `frontend/`)",
        " * DO NOT EDIT MANUALLY.",
        " */",
        "",
        "export interface OpenApiSchemas {",
    ]

    for s_name in sorted(schemas.keys()):
        ident = _safe_ident(s_name)
        ts_type = _schema_to_ts(schemas[s_name], indent=2)
        lines.append(f"  {ident}: {ts_type};")

    lines.append("}")
    lines.append("")
    lines.append("export interface OpenApiOperationSpec {")
    lines.append("  method: 'GET' | 'POST' | 'PUT' | 'DELETE' | 'PATCH';")
    lines.append("  operationId: string;")
    lines.append("  request: unknown;")
    lines.append("  response: unknown;")
    lines.append("}")
    lines.append("")
    lines.append("export interface OpenApiPaths {")

    for path_str in sorted(paths.keys()):
        path_item = paths[path_str]
        if not isinstance(path_item, dict):
            continue
        lines.append(f"  {json.dumps(path_str)}: {{")
        for method in ("get", "post", "put", "delete", "patch"):
            op = path_item.get(method)
            if not isinstance(op, dict):
                continue
            op_id = str(op.get("operationId") or f"{method}_{_safe_ident(path_str)}")
            req_ts = _extract_request_ts(op)
            resp_ts = _extract_response_ts(op)
            lines.append(f"    {method}: {{")
            lines.append(f"      operationId: {json.dumps(op_id)};")
            lines.append(f"      request: {req_ts};")
            lines.append(f"      response: {resp_ts};")
            lines.append("    };")
        lines.append("  };")

    lines.append("}")
    lines.append("")
    return "\n".join(lines)


def main() -> None:
    ap = argparse.ArgumentParser(description="Generate TypeScript contracts from OpenAPI 3.1 spec")
    ap.add_argument("--input", default="docs/contracts/openapi-v3.json")
    ap.add_argument("--output", default="frontend/src/types/openapi.generated.ts")
    ap.add_argument("--check", action="store_true", help="Exit non-zero if output file differs from generated content")
    args = ap.parse_args()

    in_path = Path(args.input).resolve()
    out_path = Path(args.output).resolve()
    if not in_path.exists():
        raise SystemExit(f"OpenAPI contract file not found: {in_path}")

    spec = json.loads(in_path.read_text(encoding="utf-8"))
    rendered = generate_ts(spec)

    if args.check:
        if not out_path.exists():
            raise SystemExit(f"Generated contract missing: {out_path}")
        existing = out_path.read_text(encoding="utf-8")
        if existing != rendered:
            raise SystemExit(f"OpenAPI TS contract out of sync with {in_path}; run `npm run gen:api-types`")
        print(f"OPENAPI_TS_SYNC_OK ({len(rendered.splitlines())} lines)")
        return

    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(rendered, encoding="utf-8")
    print(f"Generated {out_path} ({len(rendered.splitlines())} lines)")


if __name__ == "__main__":
    main()
