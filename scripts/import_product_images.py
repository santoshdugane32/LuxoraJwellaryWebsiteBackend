#!/usr/bin/env python3
"""
LUXORA — Repeatable Bulk Product Image Importer (PostgreSQL BYTEA via Admin API)

Uses only the Python standard library (zero extra packages).
Reads a CSV or JSON manifest with explicit `product_id` values — never matches by
list position. Validates magic bytes, size limits, path safety, and SHA-256
checksums BEFORE uploading. Supports `--dry-run`, idempotent retries (skips
existing checksums), and clear summary reporting.

Usage:
  Dry-run (read-only, no uploads):
    python scripts/import_product_images.py --manifest docs/sql/product-images-manifest.example.csv --base-url http://localhost:8080 --dry-run

  Approved upload (reads ADMIN JWT from environment, never CLI args):
    set LUXORA_ADMIN_TOKEN=<admin-jwt>
    python scripts/import_product_images.py --manifest my-images.csv --base-url http://localhost:8080
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import mimetypes
import os
import sys
import urllib.error
import urllib.request
import uuid
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, List, Optional, Tuple

ALLOWED_MAX_BYTES_DEFAULT = 5 * 1024 * 1024  # 5 MiB


def detect_image_mime(data: bytes) -> Optional[str]:
    if len(data) < 12:
        return None
    if data[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "image/webp"
    if data[4:8] == b"ftyp" and data[8:12] in (b"avif", b"avis", b"mif1", b"msf1"):
        return "image/avif"
    return None


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def parse_bool(value: object) -> bool:
    if isinstance(value, bool):
        return value
    if value is None:
        return False
    return str(value).strip().lower() in ("1", "true", "yes", "y")


@dataclass
class ManifestRow:
    row_number: int
    product_id: int
    file_path: Path
    alt_text: str = ""
    display_order: Optional[int] = None
    is_primary: bool = False


@dataclass
class ImportSummary:
    total_rows: int = 0
    valid_rows: int = 0
    uploaded: int = 0
    skipped_duplicates: int = 0
    failed: List[Dict[str, object]] = field(default_factory=list)
    unknown_products: List[int] = field(default_factory=list)
    products_missing_primary: List[int] = field(default_factory=list)


def load_manifest(manifest_path: Path, base_dir: Optional[Path] = None) -> Tuple[List[ManifestRow], List[Dict[str, object]]]:
    root = (base_dir or manifest_path.parent).resolve()
    rows: List[ManifestRow] = []
    errors: List[Dict[str, object]] = []

    raw_records: List[Dict[str, object]] = []
    suffix = manifest_path.suffix.lower()
    with manifest_path.open("r", encoding="utf-8-sig", newline="") as handle:
        if suffix == ".json":
            loaded = json.load(handle)
            if not isinstance(loaded, list):
                raise ValueError("JSON manifest must be an array of objects")
            raw_records = loaded
        else:
            reader = csv.DictReader(handle)
            required = {"product_id", "file_path"}
            if not reader.fieldnames or not required.issubset({h.strip() for h in reader.fieldnames}):
                raise ValueError("CSV manifest must include headers: product_id,file_path")
            raw_records = list(reader)

    for idx, rec in enumerate(raw_records, start=1):
        try:
            raw_pid = str(rec.get("product_id", "")).strip()
            if not raw_pid.isdigit() or int(raw_pid) <= 0:
                raise ValueError(f"Invalid product_id '{raw_pid}' (must be positive integer)")
            product_id = int(raw_pid)

            raw_file = str(rec.get("file_path", "")).strip()
            if not raw_file:
                raise ValueError("Missing file_path")
            candidate = (root / raw_file).resolve() if not Path(raw_file).is_absolute() else Path(raw_file).resolve()
            if not Path(raw_file).is_absolute():
                candidate.relative_to(root)  # Prevents path traversal outside base_dir

            raw_order = rec.get("display_order")
            order: Optional[int] = None
            if raw_order is not None and str(raw_order).strip() != "":
                order_val = int(str(raw_order).strip())
                if order_val < 0:
                    raise ValueError("display_order cannot be negative")
                order = order_val

            rows.append(
                ManifestRow(
                    row_number=idx,
                    product_id=product_id,
                    file_path=candidate,
                    alt_text=str(rec.get("alt_text", "") or "").strip(),
                    display_order=order,
                    is_primary=parse_bool(rec.get("is_primary")),
                )
            )
        except Exception as exc:
            errors.append({"row": idx, "error": str(exc)})

    rows.sort(key=lambda r: (r.product_id, r.display_order if r.display_order is not None else 999999, str(r.file_path)))
    return rows, errors


def http_get_json(url: str, timeout: int = 15) -> Tuple[int, object]:
    req = urllib.request.Request(url, method="GET", headers={"Accept": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as err:
        return err.code, None


def multipart_upload(
    url: str,
    token: str,
    file_name: str,
    content_type: str,
    data: bytes,
    alt_text: str,
    is_primary: bool,
    display_order: Optional[int],
    timeout: int = 30,
) -> Tuple[int, str]:
    boundary = f"----LuxoraBoundary{uuid.uuid4().hex}"
    parts: List[bytes] = []

    def add_field(name: str, value: str) -> None:
        parts.append(
            (
                f"--{boundary}\r\n"
                f'Content-Disposition: form-data; name="{name}"\r\n\r\n'
                f"{value}\r\n"
            ).encode("utf-8")
        )

    if alt_text:
        add_field("altText", alt_text)
    if is_primary:
        add_field("isPrimary", "true")
    if display_order is not None:
        add_field("displayOrder", str(display_order))

    parts.append(
        (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="file"; filename="{file_name}"\r\n'
            f"Content-Type: {content_type}\r\n\r\n"
        ).encode("utf-8")
        + data
        + b"\r\n"
    )
    parts.append(f"--{boundary}--\r\n".encode("utf-8"))
    body = b"".join(parts)

    req = urllib.request.Request(
        url,
        data=body,
        method="POST",
        headers={
            "Authorization": f"Bearer {token}",
            "Content-Type": f"multipart/form-data; boundary={boundary}",
            "Accept": "application/json",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, resp.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as err:
        return err.code, err.read().decode("utf-8", errors="replace")


def run_import(
    manifest: Path,
    base_url: str,
    dry_run: bool,
    max_bytes: int,
    token: str,
    base_dir: Optional[Path] = None,
    skip_remote_check: bool = False,
) -> ImportSummary:
    summary = ImportSummary()
    rows, parse_errors = load_manifest(manifest, base_dir=base_dir)
    summary.total_rows = len(rows) + len(parse_errors)
    summary.failed.extend(parse_errors)

    seen_checksums: Dict[int, set] = {}
    product_exists: Dict[int, bool] = {}
    primary_seen: Dict[int, bool] = {}
    api_base = base_url.rstrip("/")

    for row in rows:
        if not row.file_path.exists() or not row.file_path.is_file():
            summary.failed.append({"row": row.row_number, "product_id": row.product_id, "error": f"File not found: {row.file_path}"})
            continue
        raw = row.file_path.read_bytes()
        if len(raw) == 0:
            summary.failed.append({"row": row.row_number, "product_id": row.product_id, "error": "Empty file"})
            continue
        if len(raw) > max_bytes:
            summary.failed.append({"row": row.row_number, "product_id": row.product_id, "error": f"Exceeds max size ({len(raw)} > {max_bytes})"})
            continue
        mime = detect_image_mime(raw)
        if not mime:
            summary.failed.append({"row": row.row_number, "product_id": row.product_id, "error": "Unsupported or invalid image magic bytes"})
            continue

        digest = sha256_hex(raw)
        product_checksums = seen_checksums.setdefault(row.product_id, set())

        if not skip_remote_check and row.product_id not in product_exists:
            status, _ = http_get_json(f"{api_base}/api/products/{row.product_id}")
            if status == 200:
                product_exists[row.product_id] = True
                g_status, existing_gallery = http_get_json(f"{api_base}/api/products/{row.product_id}/images")
                if g_status == 200 and isinstance(existing_gallery, list):
                    for item in existing_gallery:
                        if isinstance(item, dict) and item.get("checksum"):
                            product_checksums.add(item["checksum"])
                        if isinstance(item, dict) and item.get("isPrimary"):
                            primary_seen[row.product_id] = True
            else:
                product_exists[row.product_id] = False
                summary.unknown_products.append(row.product_id)

        if not skip_remote_check and not product_exists.get(row.product_id, False):
            summary.failed.append({"row": row.row_number, "product_id": row.product_id, "error": "Product ID not found on backend"})
            continue

        if digest in product_checksums:
            summary.skipped_duplicates += 1
            continue

        product_checksums.add(digest)
        summary.valid_rows += 1
        if row.is_primary:
            primary_seen[row.product_id] = True
        else:
            primary_seen.setdefault(row.product_id, False)

        if dry_run:
            continue

        status, body = multipart_upload(
            url=f"{api_base}/api/products/{row.product_id}/images",
            token=token,
            file_name=row.file_path.name,
            content_type=mime,
            data=raw,
            alt_text=row.alt_text,
            is_primary=row.is_primary,
            display_order=row.display_order,
        )
        if status in (200, 201):
            summary.uploaded += 1
        elif status == 409:
            summary.skipped_duplicates += 1
        else:
            summary.failed.append({"row": row.row_number, "product_id": row.product_id, "status": status, "error": body[:200]})

    summary.products_missing_primary = sorted(pid for pid, has_p in primary_seen.items() if not has_p)
    return summary


def main() -> int:
    parser = argparse.ArgumentParser(description="LUXORA PostgreSQL product image bulk importer")
    parser.add_argument("--manifest", required=True, help="CSV or JSON manifest path")
    parser.add_argument("--base-dir", default=None, help="Base folder for relative image paths")
    parser.add_argument("--base-url", default="http://localhost:8080", help="Backend origin (e.g. http://localhost:8080)")
    parser.add_argument("--max-bytes", type=int, default=ALLOWED_MAX_BYTES_DEFAULT, help="Max file size in bytes")
    parser.add_argument("--dry-run", action="store_true", help="Validate files and IDs without uploading")
    parser.add_argument("--offline-dry-run", action="store_true", help="Validate manifest and magic bytes locally only (implies --dry-run)")
    args = parser.parse_args()

    dry_run = args.dry_run or args.offline_dry_run
    token = os.environ.get("LUXORA_ADMIN_TOKEN", "").strip()
    if not dry_run and not token:
        print("ERROR: Set LUXORA_ADMIN_TOKEN environment variable for uploads, or pass --dry-run.", file=sys.stderr)
        return 2

    summary = run_import(
        manifest=Path(args.manifest),
        base_url=args.base_url,
        dry_run=dry_run,
        max_bytes=args.max_bytes,
        token=token,
        base_dir=Path(args.base_dir) if args.base_dir else None,
        skip_remote_check=args.offline_dry_run,
    )
    print(json.dumps({
        "dryRun": dry_run,
        "offlineDryRun": args.offline_dry_run,
        "totalRows": summary.total_rows,
        "validRows": summary.valid_rows,
        "uploaded": summary.uploaded,
        "skippedDuplicates": summary.skipped_duplicates,
        "unknownProducts": sorted(set(summary.unknown_products)),
        "productsMissingExplicitPrimary": summary.products_missing_primary,
        "failed": summary.failed,
    }, indent=2))
    return 1 if summary.failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
