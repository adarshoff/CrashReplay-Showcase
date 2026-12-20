"""Incident storage: Firestore for metadata, Cloud Storage for files.

Set LOCAL_STORE=1 to keep everything in ./local_data instead, for development
without Google Cloud.
"""
import json
import os
import pathlib
import time

LOCAL = os.environ.get("LOCAL_STORE") == "1"
BUCKET = os.environ.get("BUCKET", "")
COLLECTION = "incidents"

if LOCAL:
    ROOT = pathlib.Path(__file__).parent / "local_data"
    ROOT.mkdir(exist_ok=True)
else:
    from google.cloud import firestore, storage

    _db = firestore.Client()
    _bucket = storage.Client().bucket(BUCKET)


def put_file(path: str, data: bytes, content_type: str) -> str:
    if LOCAL:
        p = ROOT / path
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(data)
        return str(p)
    blob = _bucket.blob(path)
    blob.upload_from_string(data, content_type=content_type)
    return f"gs://{BUCKET}/{path}"


def get_file(path: str) -> bytes:
    if LOCAL:
        return (ROOT / path).read_bytes()
    return _bucket.blob(path).download_as_bytes()


def save(doc_id: str, doc: dict) -> None:
    doc = {**doc, "updatedAt": time.time()}
    if LOCAL:
        (ROOT / f"{doc_id}.json").write_text(json.dumps(doc))
        return
    _db.collection(COLLECTION).document(doc_id).set(doc)


def update(doc_id: str, fields: dict) -> None:
    if LOCAL:
        doc = load(doc_id) or {}
        doc.update(fields)
        save(doc_id, doc)
        return
    _db.collection(COLLECTION).document(doc_id).set({**fields, "updatedAt": time.time()}, merge=True)


def load(doc_id: str) -> dict | None:
    if LOCAL:
        p = ROOT / f"{doc_id}.json"
        return json.loads(p.read_text()) if p.exists() else None
    snap = _db.collection(COLLECTION).document(doc_id).get()
    return snap.to_dict() if snap.exists else None


def all_docs() -> list[dict]:
    if LOCAL:
        docs = [json.loads(p.read_text()) for p in ROOT.glob("*.json")]
    else:
        docs = [d.to_dict() for d in _db.collection(COLLECTION).stream()]
    return sorted(docs, key=lambda d: d.get("uploadedAt", 0), reverse=True)


def delete(doc_id: str) -> None:
    if LOCAL:
        (ROOT / f"{doc_id}.json").unlink(missing_ok=True)
        return
    _db.collection(COLLECTION).document(doc_id).delete()


def find_by(field: str, value) -> dict | None:
    """The first record whose [field] equals [value], or None."""
    if LOCAL:
        return next((d for d in all_docs() if d.get(field) == value), None)
    hits = _db.collection(COLLECTION).where(field, "==", value).limit(1).stream()
    return next((h.to_dict() for h in hits), None)
