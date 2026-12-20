"""Seeds CrashReplay Cloud with clearly labelled SIMULATED rides around Bengaluru.

Takes the synthetic traces in testdata/synthetic, adds a GPS track along a real
Bengaluru road at the speed the crash engine reconstructs for that trace, tags the
file `simulated=true`, and uploads it as one of four demo riders. The dashboard shows
these as Simulated; they exist so the fleet table and road-risk map have data to show.

    python cloud/tools/seed_demo.py https://<service-url> <passcode>
"""
import io
import json
import math
import pathlib
import subprocess
import sys
import urllib.request
import uuid

ROOT = pathlib.Path(__file__).resolve().parents[2]
SYN = ROOT / "testdata" / "synthetic"
ENGINE = ROOT / "cloud" / "engine" / "build" / "install" / "engine" / "bin" / "engine"

# (start lat, start lon, bearing degrees): straight stretches of real Bengaluru roads.
ROADS = {
    "MG Road": (12.97520, 77.60430, 96),
    "Indiranagar 100 Feet Road": (12.96410, 77.64090, 8),
    "Hosur Road, Bommanahalli": (12.91050, 77.62860, 148),
    "Bannerghatta Road": (12.90120, 77.59950, 186),
    "Outer Ring Road, Bellandur": (12.92710, 77.67180, 25),
    "Old Airport Road": (12.96060, 77.65060, 100),
}

RIDES = [
    ("Rider A", "steady_ride", "MG Road"), ("Rider A", "city_ride", "Indiranagar 100 Feet Road"),
    ("Rider A", "pothole", "Hosur Road, Bommanahalli"), ("Rider A", "steady_ride", "Old Airport Road"),
    ("Rider B", "city_ride", "Hosur Road, Bommanahalli"), ("Rider B", "hard_brake", "Hosur Road, Bommanahalli"),
    ("Rider B", "swerve_left", "Outer Ring Road, Bellandur"), ("Rider B", "pothole", "Bannerghatta Road"),
    ("Rider B", "frontal_impact", "Outer Ring Road, Bellandur"),
    ("Rider C", "steady_ride", "Bannerghatta Road"), ("Rider C", "pothole", "Hosur Road, Bommanahalli"),
    ("Rider C", "hard_brake", "MG Road"), ("Rider C", "side_impact", "Old Airport Road"),
    ("Rider D", "city_ride", "Old Airport Road"), ("Rider D", "swerve_left", "MG Road"),
    ("Rider D", "hard_brake", "Outer Ring Road, Bellandur"), ("Rider D", "pothole", "Outer Ring Road, Bellandur"),
]


def engine(csv_text: str) -> dict:
    cmd = [str(ENGINE) + ".bat"] if sys.platform == "win32" else [str(ENGINE)]
    out = subprocess.run(cmd + ["-"], input=csv_text, capture_output=True, text=True, check=True, shell=sys.platform == "win32")
    return json.loads(out.stdout)


def with_gps(name: str, rider: str, road: str, offset_m: float) -> str:
    lines = (SYN / f"{name}.csv").read_text().splitlines()
    head = [l for l in lines if l.startswith("#")]
    cols = next(l for l in lines if l.startswith("t_nanos"))
    rows = [l for l in lines if l and not l.startswith("#") and not l.startswith("t_nanos")]
    imu = [r for r in rows if r.split(",")[1] != ""]  # drop any existing GPS rows

    # Speed over time, as the engine reconstructs it from the motion sensors alone.
    plain = "\n".join(head + [cols] + imu) + "\n"
    analysis = engine(plain)
    speeds = analysis["timeline"]["speedSeriesKmh"]
    t0 = int(imu[0].split(",")[0])
    # The speed series starts where the reconstructed window starts (the trace start
    # for these short synthetic traces), so its first point is anchored to t0.
    first_ms = speeds[0]["tMs"] if speeds else 0

    lat0, lon0, bearing = ROADS[road]
    lat0 += offset_m / 111_320 * math.cos(math.radians(bearing))
    lon0 += offset_m / (111_320 * math.cos(math.radians(lat0))) * math.sin(math.radians(bearing))
    gps_rows, dist, last_ms = [], 0.0, first_ms
    for p in speeds[:: max(1, len(speeds) // max(1, int((speeds[-1]["tMs"] - first_ms) / 1000)))]:
        dist += p["v"] / 3.6 * (p["tMs"] - last_ms) / 1000
        last_ms = p["tMs"]
        lat = lat0 + dist / 111_320 * math.cos(math.radians(bearing))
        lon = lon0 + dist / (111_320 * math.cos(math.radians(lat0))) * math.sin(math.radians(bearing))
        t_ns = t0 + (p["tMs"] - first_ms) * 1_000_000
        gps_rows.append(f"{t_ns},,,,,,,,,,,,,,{lat:.6f},{lon:.6f},{p['v'] / 3.6:.3f},{bearing},5")

    data = sorted(imu + gps_rows, key=lambda r: int(r.split(",")[0]))
    meta = [h for h in head if not h.startswith("# scenario")] + [
        f"# scenario={name}", "# simulated=true", f"# rider={rider}", f"# road={road}",
        f"# incident_id=sim-{uuid.uuid4().hex[:8]}",
    ]
    return "\n".join(meta + [cols] + data) + "\n"


def upload(url: str, passcode: str, rider: str, csv_text: str, filename: str) -> dict:
    boundary = uuid.uuid4().hex
    body = io.BytesIO()
    for name, value in (("rider", rider),):
        body.write(f"--{boundary}\r\nContent-Disposition: form-data; name=\"{name}\"\r\n\r\n{value}\r\n".encode())
    body.write(f"--{boundary}\r\nContent-Disposition: form-data; name=\"trace\"; filename=\"{filename}\"\r\n"
               f"Content-Type: text/csv\r\n\r\n".encode() + csv_text.encode() + b"\r\n")
    body.write(f"--{boundary}--\r\n".encode())
    req = urllib.request.Request(f"{url}/api/upload", data=body.getvalue(), method="POST", headers={
        "Content-Type": f"multipart/form-data; boundary={boundary}", "x-passcode": passcode})
    with urllib.request.urlopen(req, timeout=180) as r:
        return json.loads(r.read())


if __name__ == "__main__":
    url, passcode = sys.argv[1].rstrip("/"), sys.argv[2]
    for i, (rider, name, road) in enumerate(RIDES):
        csv_text = with_gps(name, rider, road, offset_m=(i % 4) * 120)
        doc = upload(url, passcode, rider, csv_text, f"simulated-{name}.csv")
        print(f"{rider:8} {name:15} {road:28} -> {doc['kind']:5} points={len(doc.get('mapPoints') or [])}")
