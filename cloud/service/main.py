"""CrashReplay Cloud: the consent-based layer for fleets, driving schools and insurers.

The phone app stays fully offline. Riders choose what to upload here: a trace they
exported from the app, and optionally a dashcam clip. Everything below works only on
what was shared.
"""
import hashlib
import json
import os
import time
import uuid

from fastapi import FastAPI, File, Form, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse, JSONResponse, Response
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

import ai
import engine
import store

app = FastAPI(title="CrashReplay Cloud")
STATIC = os.path.join(os.path.dirname(__file__), "static")
PASSCODE = os.environ.get("PASSCODE", "")
MAX_TRACE = 30 * 1024 * 1024
MAX_VIDEO = 60 * 1024 * 1024


def _changes_records(request: Request) -> bool:
    """Uploading and deleting change what everyone sees; viewing and asking Gemini do not."""
    path, method = request.url.path, request.method
    if method == "DELETE" and path.startswith("/api/incidents/"):
        return True
    return method == "POST" and (path == "/api/upload" or (path.startswith("/api/incidents/") and path.endswith("/video")))


@app.middleware("http")
async def passcode_gate(request: Request, call_next):
    """The dashboard is open to view, so evaluators can browse shared records.
    The shared passcode is still needed to upload or delete a record (the app sends it)."""
    if PASSCODE and _changes_records(request):
        if PASSCODE not in (request.headers.get("x-passcode"), request.query_params.get("p")):
            return JSONResponse({"detail": "Passcode required."}, status_code=401)
    return await call_next(request)


@app.get("/")
def index():
    return FileResponse(os.path.join(STATIC, "index.html"))


app.mount("/static", StaticFiles(directory=STATIC), name="static")


@app.get("/api/config")
def config():
    return {"mapsKey": os.environ.get("MAPS_KEY", ""), "passcodeRequired": False, "editPasscode": bool(PASSCODE), "model": ai.MODEL}


# ------------------------------------------------------------------------ uploads

@app.post("/api/upload")
async def upload(
    trace: UploadFile = File(...),
    rider: str = Form("Rider"),
    placement: str = Form("UNKNOWN"),
    video: UploadFile | None = File(None),
    videoOffsetMs: int | None = Form(None),
    statement: str = Form(""),
    plates: str = Form(""),
    photos: list[UploadFile] | None = File(None),
    report: UploadFile | None = File(None),
    source: str = Form("dashboard"),
):
    csv = await trace.read()
    if len(csv) > MAX_TRACE:
        raise HTTPException(413, "The trace file is too large.")
    try:
        analysis = engine.analyse(csv, placement)
    except ValueError as e:
        raise HTTPException(400, str(e))

    # The same record sent again (e.g. after the rider added a statement or the report)
    # updates the existing entry instead of creating a duplicate. Matched by its SHA-256,
    # which is the record's fingerprint.
    sha = hashlib.sha256(csv).hexdigest()
    previous = store.find_by("sha256", sha)
    doc_id = previous["id"] if previous else time.strftime("%Y%m%d-%H%M%S") + "-" + uuid.uuid4().hex[:6]
    store.put_file(f"{doc_id}/trace.csv", csv, "text/csv")
    store.put_file(f"{doc_id}/analysis.json", json.dumps(analysis).encode(), "application/json")
    timeline = analysis["timeline"]
    doc = {
        "id": doc_id,
        "rider": rider.strip() or "Rider",
        "uploadedAt": previous.get("uploadedAt", time.time()) if previous else time.time(),
        "resentAt": time.time() if previous else None,
        "kind": "crash" if analysis.get("trigger") else "ride",
        "fileName": trace.filename,
        "sha256": sha,
        "impact": timeline.get("impact"),
        "eventCount": len(timeline.get("events", [])),
        "gpsAvailable": timeline.get("gpsAvailable"),
        "review": analysis.get("review"),
        "preset": analysis.get("preset"),
        "simulated": (analysis.get("meta") or {}).get("simulated") == "true",
        "mapPoints": map_points(analysis, doc_id),
        "video": None,
        "videoOffsetMs": videoOffsetMs,
        "source": source,
        "statement": _statement(statement),
        "plates": [p.strip() for p in plates.split(",") if p.strip()],
        "photoCount": 0,
        "hasReport": False,
    }
    if previous:
        for keep in ("summary", "secondOpinion"):
            if previous.get(keep):
                doc[keep] = previous[keep]
        if previous.get("video") and not (video is not None and video.filename):
            doc["video"], doc["videoOffsetMs"] = previous["video"], previous.get("videoOffsetMs")
    if video is not None and video.filename:
        doc["video"] = await _save_video(doc_id, video)
        doc["secondOpinion"] = None
    for i, photo in enumerate(p for p in (photos or []) if p.filename):
        store.put_file(f"{doc_id}/photos/{i}.jpg", await photo.read(), photo.content_type or "image/jpeg")
        doc["photoCount"] = i + 1
    if report is not None and report.filename:
        store.put_file(f"{doc_id}/report.pdf", await report.read(), "application/pdf")
        doc["hasReport"] = True
    store.save(doc_id, doc)
    return doc


def _statement(text: str) -> dict | None:
    """The phone's statement check, as the phone verified it (never re-judged here)."""
    try:
        return json.loads(text) if text.strip() else None
    except ValueError:
        return None


async def _save_video(doc_id: str, video: UploadFile) -> dict:
    data = await video.read()
    if len(data) > MAX_VIDEO:
        raise HTTPException(413, "The video is larger than 60 MB.")
    mime = video.content_type or ""
    if not mime.startswith("video/"):
        # Some uploaders send octet-stream; browsers need a video type to play it.
        mime = "video/webm" if (video.filename or "").lower().endswith(".webm") else "video/mp4"
    store.put_file(f"{doc_id}/video", data, mime)
    return {"mime": mime, "name": video.filename, "bytes": len(data)}


@app.post("/api/incidents/{doc_id}/video")
async def add_video(doc_id: str, video: UploadFile = File(...)):
    _doc(doc_id)
    info = await _save_video(doc_id, video)
    store.update(doc_id, {"video": info, "secondOpinion": None})
    return info


# ----------------------------------------------------------------------- reading

@app.get("/api/incidents")
def incidents():
    return [{k: v for k, v in d.items() if k not in ("mapPoints", "statement")} for d in store.all_docs()]


@app.get("/api/incidents/{doc_id}/video-file")
def video_file(doc_id: str):
    doc = _doc(doc_id)
    if not doc.get("video"):
        raise HTTPException(404, "No video for this record.")
    return Response(store.get_file(f"{doc_id}/video"), media_type=doc["video"]["mime"])


@app.get("/api/incidents/{doc_id}/photos/{n}")
def photo(doc_id: str, n: int):
    doc = _doc(doc_id)
    if not 0 <= n < (doc.get("photoCount") or 0):
        raise HTTPException(404, "No such photo.")
    return Response(store.get_file(f"{doc_id}/photos/{n}.jpg"), media_type="image/jpeg")


@app.get("/api/incidents/{doc_id}/report")
def report_pdf(doc_id: str):
    if not _doc(doc_id).get("hasReport"):
        raise HTTPException(404, "The rider did not send a report.")
    return Response(store.get_file(f"{doc_id}/report.pdf"), media_type="application/pdf",
                    headers={"Content-Disposition": f'inline; filename="CrashReplay-{doc_id}.pdf"'})


@app.get("/api/incidents/{doc_id}")
def incident(doc_id: str):
    doc = _doc(doc_id)
    doc["analysis"] = _analysis(doc_id)
    return doc


@app.delete("/api/incidents/{doc_id}")
def remove(doc_id: str):
    _doc(doc_id)
    store.delete(doc_id)
    return {"deleted": doc_id}


class Fingerprint(BaseModel):
    fingerprint: str


@app.post("/api/incidents/{doc_id}/verify")
def verify(doc_id: str, body: Fingerprint):
    """Compares the fingerprint printed on the rider's report with the uploaded record."""
    doc = _doc(doc_id)
    given = body.fingerprint.strip().lower().replace(" ", "")
    status = "MATCHES" if given == doc["sha256"] else "CHANGED"
    return {"status": status, "uploaded": doc["sha256"], "given": given}


# --------------------------------------------------------------------- Gemini

@app.post("/api/incidents/{doc_id}/second-opinion")
def second_opinion(doc_id: str):
    doc = _doc(doc_id)
    if not doc.get("video"):
        raise HTTPException(400, "Add the dashcam clip first.")
    result = ai.second_opinion(store.get_file(f"{doc_id}/video"), doc["video"]["mime"], _analysis(doc_id))
    store.update(doc_id, {"secondOpinion": result})
    return result


@app.post("/api/incidents/{doc_id}/summary")
def summary(doc_id: str):
    _doc(doc_id)
    text = ai.summary(_analysis(doc_id))
    store.update(doc_id, {"summary": text})
    return {"summary": text}


class Chat(BaseModel):
    question: str
    incidentId: str | None = None
    lang: str = "en"
    history: list[dict] = []


@app.post("/api/copilot")
def copilot(body: Chat):
    analysis = _analysis(body.incidentId) if body.incidentId else None
    return {"answer": ai.copilot(body.question, analysis, body.history, body.lang)}


@app.get("/api/fleet")
def fleet():
    riders: dict[str, list] = {}
    for d in store.all_docs():
        riders.setdefault(d.get("rider", "Rider"), []).append(d)
    out = []
    for name, docs in riders.items():
        reviews = [d["review"] for d in docs if d.get("review")]
        out.append({
            "rider": name,
            "rides": len([d for d in docs if d.get("kind") == "ride"]),
            "crashes": len([d for d in docs if d.get("kind") == "crash"]),
            "hardBrakes": sum(r.get("hardBrakes", 0) for r in reviews),
            "swerves": sum(r.get("swerves", 0) for r in reviews),
            "averageScore": round(sum(r.get("score", 0) for r in reviews) / len(reviews)) if reviews else None,
        })
    return out


@app.post("/api/fleet/{rider}/coaching")
def coaching(rider: str):
    docs = [d for d in store.all_docs() if d.get("rider") == rider]
    if not docs:
        raise HTTPException(404, "No rides for this rider.")
    return ai.coaching(rider, docs)


@app.get("/api/map")
def road_map():
    points = []
    for d in store.all_docs():
        points.extend(d.get("mapPoints") or [])
    return points


# ---------------------------------------------------------------------- helpers

def map_points(analysis: dict, doc_id: str) -> list[dict]:
    """Places crashes, hard brakes, swerves and potholes on the GPS track."""
    gps = analysis.get("gps") or []
    if not gps:
        return []

    def at(t_ms):
        g = min(gps, key=lambda p: abs(p["tMs"] - t_ms))
        return (g["lat"], g["lon"]) if abs(g["tMs"] - t_ms) <= 3000 else None

    pts = []
    for e in analysis["timeline"].get("events", []):
        kind = {"IMPACT": "crash", "HARD_BRAKE": "hard_brake", "SWERVE_LEFT": "swerve", "SWERVE_RIGHT": "swerve"}.get(e["type"])
        if kind and (pos := at(e["tMs"])):
            pts.append({"kind": kind, "lat": pos[0], "lon": pos[1], "incident": doc_id, "peakG": e.get("peakG")})
    for p in analysis.get("potholes", []):
        if pos := at(p["tMs"]):
            pts.append({"kind": "pothole", "lat": pos[0], "lon": pos[1], "incident": doc_id, "peakG": p.get("verticalG")})
    return pts


def _doc(doc_id: str) -> dict:
    doc = store.load(doc_id)
    if not doc:
        raise HTTPException(404, "No such incident.")
    return doc


def _analysis(doc_id: str) -> dict:
    return json.loads(store.get_file(f"{doc_id}/analysis.json"))
