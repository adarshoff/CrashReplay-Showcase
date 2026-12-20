"""Gemini features of CrashReplay Cloud.

The rule from the phone carries over: Gemini describes and explains, plain code
compares and verifies, and nothing here ever says who is at fault.
"""
import json
import os
import re

from google import genai
from google.genai import types

MODEL = os.environ.get("GEMINI_MODEL", "gemini-3.5-flash")
_client = None


def client() -> genai.Client:
    global _client
    if _client is None:
        if os.environ.get("GEMINI_API_KEY"):
            _client = genai.Client(api_key=os.environ["GEMINI_API_KEY"])
        else:
            _client = genai.Client(
                vertexai=True,
                project=os.environ.get("GOOGLE_CLOUD_PROJECT"),
                location=os.environ.get("VERTEX_LOCATION", "asia-south1"),
            )
    return _client


# ----------------------------------------------------------------- neutrality guard

FAULT_WORDS = re.compile(
    r"\b(at fault|your fault|his fault|her fault|their fault|to blame|blame[sd]?|caused the (crash|accident|collision)|"
    r"guilty|negligen\w*|responsible for the (crash|accident|collision)|reckless)\b",
    re.IGNORECASE,
)


def neutral(text: str) -> str:
    """Replaces blame wording with a neutral note; the app never assigns fault."""
    return FAULT_WORDS.sub("[fault is not determined by CrashReplay]", text)


# ------------------------------------------------------------------ facts for prompts

def facts(analysis: dict) -> dict:
    """The verified numbers Gemini may use, and nothing else."""
    t = analysis.get("timeline", {})
    events = [
        {k: v for k, v in {**e, "secondsFromImpact": round(e["tMs"] / 1000, 1)}.items() if k not in ("tMs", "note")}
        for e in t.get("events", [])
    ]
    return {
        "impact": t.get("impact"),
        "events": events,
        "gpsAvailable": t.get("gpsAvailable"),
        "speedBeforeImpactKmh": _speed_before(t),
        "detectorPreset": analysis.get("preset"),
        "notes": t.get("notes", []),
    }


def _speed_before(t: dict):
    pts = [p for p in t.get("speedSeriesKmh", []) if -1500 <= p["tMs"] <= -200]
    return pts[-1]["v"] if pts else None


# ------------------------------------------------------------- 1. second opinion

ZONES = ["FRONT", "REAR", "LEFT", "RIGHT", "UNCLEAR"]

SECOND_OPINION_SCHEMA = types.Schema(
    type=types.Type.OBJECT,
    properties={
        "impactVisible": types.Schema(type=types.Type.STRING, enum=["YES", "NO", "UNCLEAR"]),
        "impactVideoSeconds": types.Schema(type=types.Type.NUMBER, nullable=True),
        "contactSide": types.Schema(type=types.Type.STRING, enum=ZONES),
        "observations": types.Schema(type=types.Type.ARRAY, items=types.Schema(type=types.Type.STRING)),
        "limitations": types.Schema(type=types.Type.ARRAY, items=types.Schema(type=types.Type.STRING)),
    },
    required=["impactVisible", "contactSide", "observations", "limitations"],
)


def second_opinion(video: bytes, mime: str, analysis: dict) -> dict:
    """Gemini watches the clip; code then compares its view with the sensor record."""
    prompt = (
        "You are reviewing dashcam footage recorded by a phone mounted in a vehicle, for an "
        "evidence report. Describe only what is visible. Do not guess and do not judge who is at fault.\n"
        "1. Is a collision or sudden jolt visible? Give the time in seconds from the start of the clip.\n"
        "2. Which part of the camera's own vehicle makes contact: FRONT, REAR, LEFT, RIGHT, or UNCLEAR. "
        "The camera faces forward unless the footage clearly shows otherwise.\n"
        "3. List short, neutral observations (road, light, weather, other road users, signals, visible speed cues).\n"
        "4. List limitations (blur, darkness, obstructions, clip too short).\n"
        "Use plain words like 'the video shows' and 'not visible'."
    )
    resp = client().models.generate_content(
        model=MODEL,
        contents=[types.Part.from_bytes(data=video, mime_type=mime), prompt],
        config=types.GenerateContentConfig(
            response_mime_type="application/json",
            response_schema=SECOND_OPINION_SCHEMA,
            temperature=0.1,
        ),
    )
    view = json.loads(resp.text)
    view["observations"] = [neutral(o) for o in view.get("observations", [])]
    view["limitations"] = [neutral(o) for o in view.get("limitations", [])]

    # The comparison is code, not the model.
    impact = (analysis.get("timeline") or {}).get("impact") or {}
    sensor_zone = impact.get("zone", "UNKNOWN")
    video_zone = view.get("contactSide", "UNCLEAR")
    if view.get("impactVisible") != "YES" or video_zone == "UNCLEAR" or sensor_zone in (None, "UNKNOWN"):
        verdict, why = "UNCLEAR", "The video or the sensor record does not show the contact side clearly enough to compare."
    elif video_zone == sensor_zone:
        verdict, why = "CONSISTENT", f"Both the video and the sensors show contact at the {sensor_zone.lower()}."
    else:
        verdict, why = "MISMATCH", (
            f"The sensors indicate contact at the {sensor_zone.lower()}, but the video appears to show the "
            f"{video_zone.lower()}. Flagged for human review."
        )
    return {"video": view, "sensorZone": sensor_zone, "verdict": verdict, "explanation": why, "model": MODEL}


# ---------------------------------------------------------------- 2. claim copilot

LANG = {"en": "English", "hi": "Hindi", "ta": "Tamil"}

CHECKLIST = {
    "immediate": [
        "Make sure everyone is safe; call 112 for police, ambulance or fire if anyone is hurt or traffic is at risk.",
        "Help the injured if you can; India's Good Samaritan rules protect people who help accident victims.",
        "Take photos of the vehicles, number plates, road and surroundings, and note witnesses' contact details.",
    ],
    "police": [
        "Report the accident to the nearest police station; for injuries or deaths a First Information Report (FIR) is registered.",
        "Ask for a copy of the FIR or the report number.",
    ],
    "insurer": [
        "Inform your insurer as soon as possible, using the claim number process in your policy.",
        "Do not move or repair the vehicle before the insurer's surveyor inspects it, unless the insurer allows it.",
    ],
    "documents": [
        "Driving licence, vehicle registration certificate (RC) and insurance policy",
        "FIR copy or police report number",
        "Medical records and bills, if anyone was injured",
        "Photos and the CrashReplay report, including its record fingerprint",
    ],
    "tribunal": [
        "For injury or death compensation, a claim can be filed before the Motor Accident Claims Tribunal (MACT).",
        "Claims have time limits, so act promptly and check the current limit with a lawyer or legal-aid service.",
        "Free legal aid is available through the District Legal Services Authority (DLSA).",
    ],
}


def copilot(question: str, analysis: dict | None, history: list[dict], lang: str = "en") -> str:
    """Answers questions about what to do after a crash, using two skills as tools."""

    def incident_facts() -> dict:
        """Returns the verified facts the phone recorded for this crash (impact, events, speed)."""
        return facts(analysis) if analysis else {"note": "No incident is attached to this chat."}

    def claim_checklist(stage: str) -> list[str]:
        """Returns the general checklist for a stage: immediate, police, insurer, documents or tribunal."""
        return CHECKLIST.get(stage, sum(CHECKLIST.values(), []))

    system = (
        f"You are the CrashReplay claim copilot for road crashes in India. Reply in {LANG.get(lang, 'English')}, "
        "in short, plain sentences and numbered steps. Use the incident_facts tool for any number about this crash "
        "and never invent numbers. Use the claim_checklist tool for procedures. This is general information, not "
        "legal advice: say so once when you discuss legal steps, and suggest a lawyer or the free District Legal "
        "Services Authority for decisions. Never say or imply who is at fault; describe what the data shows."
    )
    chat = client().chats.create(
        model=MODEL,
        history=[types.Content(role=h["role"], parts=[types.Part(text=h["text"])]) for h in history[-10:]],
        config=types.GenerateContentConfig(
            system_instruction=system,
            tools=[incident_facts, claim_checklist],
            temperature=0.3,
        ),
    )
    return neutral(chat.send_message(question).text or "")


# ----------------------------------------------------------------- 3. rider coaching

def coaching(rider: str, rides: list[dict]) -> dict:
    """Totals are computed here; Gemini only turns them into kind, specific coaching."""
    reviews = [r["review"] for r in rides if r.get("review")]
    totals = {
        "rides": len(reviews),
        "distanceKm": round(sum(r.get("distanceKm") or 0 for r in reviews), 2),
        "hardBrakes": sum(r.get("hardBrakes", 0) for r in reviews),
        "hardAccelerations": sum(r.get("hardAccelerations", 0) for r in reviews),
        "swerves": sum(r.get("swerves", 0) for r in reviews),
        "averageScore": round(sum(r.get("score", 0) for r in reviews) / len(reviews)) if reviews else None,
        "topSpeedKmh": max((r.get("topSpeedKmh") or 0 for r in reviews), default=None),
    }
    prompt = (
        "Write coaching for a delivery rider's fleet manager from these ride totals. "
        f"Rider: {rider}. Totals: {json.dumps(totals)}.\n"
        "Return JSON with 'summary' (two sentences, using only the numbers given) and 'tips' (up to three short, "
        "specific, encouraging tips). Never blame; describe habits the data shows."
    )
    resp = client().models.generate_content(
        model=MODEL,
        contents=prompt,
        config=types.GenerateContentConfig(
            response_mime_type="application/json",
            response_schema=types.Schema(
                type=types.Type.OBJECT,
                properties={
                    "summary": types.Schema(type=types.Type.STRING),
                    "tips": types.Schema(type=types.Type.ARRAY, items=types.Schema(type=types.Type.STRING)),
                },
                required=["summary", "tips"],
            ),
            temperature=0.4,
        ),
    )
    out = json.loads(resp.text)
    out["summary"] = neutral(out.get("summary", ""))
    out["tips"] = [neutral(t) for t in out.get("tips", [])]
    out["totals"] = totals
    return out


# ------------------------------------------------------------- 4. incident summary

def summary(analysis: dict) -> str:
    """A neutral three-sentence summary of a shared report, for an insurer or fleet."""
    prompt = (
        "Write a neutral summary of this crash record for an insurance reviewer, in at most three short, plain "
        "sentences. Use only these facts and keep every number as given; times are seconds before (negative) or "
        "after the impact. Mention the impact side and force, what happened just before, and whether speed came "
        "from GPS or motion sensors. Skip technical processing notes. Use wording like 'the data shows' and "
        f"'consistent with'. Never say who is at fault.\nFacts: {json.dumps(facts(analysis))}"
    )
    resp = client().models.generate_content(
        model=MODEL, contents=prompt, config=types.GenerateContentConfig(temperature=0.2)
    )
    return neutral(resp.text or "")
