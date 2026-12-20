"""Runs the phone's crash engine (cloud/engine) on an uploaded trace."""
import json
import os
import subprocess
import tempfile

ENGINE = os.environ.get("ENGINE_BIN", os.path.join(os.path.dirname(__file__), "engine", "bin", "engine"))


def analyse(csv_bytes: bytes, placement: str = "UNKNOWN") -> dict:
    """Same reconstruction as the phone: timeline, trigger, review, candidates, series."""
    with tempfile.NamedTemporaryFile(suffix=".csv", delete=False) as f:
        f.write(csv_bytes)
        path = f.name
    try:
        cmd = [ENGINE, path, placement]
        if os.name == "nt":
            cmd = ["cmd", "/c", ENGINE + ".bat", path, placement]
        out = subprocess.run(cmd, capture_output=True, text=True, timeout=120, check=True)
        return json.loads(out.stdout)
    except subprocess.CalledProcessError as e:
        raise ValueError(f"The trace could not be read: {e.stderr.strip()[-300:]}") from e
    finally:
        os.unlink(path)
