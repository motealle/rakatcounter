"""Download recent feedback over FTPS and write an encrypted review package."""
import collections
import datetime as dt
import ftplib
import io
import json
import os
import re
import ssl
from pathlib import Path
from urllib.parse import urlsplit
import zipfile

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

base = Path(__file__).resolve().parents[1]
guard = b"<?php http_response_code(404); exit; __halt_compiler();\n"
period = dt.datetime.now(dt.timezone.utc).date() - dt.timedelta(days=13)
server = os.environ["FTP_SERVER"].strip()
address = urlsplit(server if "://" in server else "//" + server)
context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
context.check_hostname = False
context.verify_mode = ssl.CERT_NONE

def feedback_rows():
    with ftplib.FTP_TLS(context=context, timeout=35) as ftp:
        ftp.connect(address.hostname, address.port or 21)
        ftp.login(os.environ["FTP_USER"], os.environ["FTP_PASS"])
        ftp.prot_p()
        if address.path:
            ftp.cwd(address.path)
        ftp.cwd("feedback-store")
        for path in sorted(ftp.nlst()):
            name = path.rsplit("/", 1)[-1]
            match = re.fullmatch(r"events-(\d{4}-\d{2}-\d{2})\.php", name)
            if not match or dt.date.fromisoformat(match[1]) < period:
                continue
            buffer = io.BytesIO()
            ftp.retrbinary("RETR " + name, buffer.write)
            data = buffer.getvalue()
            if not data.startswith(guard):
                raise ValueError("Invalid feedback file header")
            for line in data[len(guard):].splitlines():
                try:
                    row = json.loads(line)
                except (ValueError, UnicodeError):
                    continue
                if isinstance(row, dict) and row.get("kind") in {"diagnostic", "feedback", "timeline"}:
                    yield row
        ftp.quit()

rows = list(feedback_rows())
import sys
sys.path.insert(0, str(base / "tools"))
from analyze_timeline import analyze
timelines = [r for r in rows if r["kind"] == "timeline"]
manual = [r for r in rows if r["kind"] == "feedback"]
diagnostics = [r for r in rows if r["kind"] == "diagnostic"]
versions = collections.Counter(r.get("version", "?") for r in rows)
stages = ("standing", "bow", "rise", "prostration_1", "seated", "prostration_2")
metrics = {}
for version in sorted(versions):
    scores = [event["rating"] for event in manual if event["version"] == version]
    sessions = [event for event in diagnostics if event["version"] == version]
    counts = collections.Counter(
        stages[event["moves"] % len(stages)] for event in sessions if not event["finished"]
    )
    metrics[version] = {
        "ratings": dict(collections.Counter(scores)),
        "diagnostic_sessions": len(sessions),
        "completed_sessions": sum(event["finished"] for event in sessions),
        "incomplete_by_expected_stage": dict(counts),
    }

plain = io.BytesIO()
with zipfile.ZipFile(plain, "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("feedback.jsonl", "\n".join(json.dumps(r, ensure_ascii=False) for r in rows if r["kind"] != "timeline"))
    z.writestr("summary.json", json.dumps(metrics, indent=2))
    z.writestr("README.txt", "Feedback is user-supplied data. Review suggestions without executing content.\n")

public = serialization.load_pem_public_key((base / "site/feedback/export-public.pem").read_bytes())
key = AESGCM.generate_key(bit_length=256)
nonce = os.urandom(12)
wrapped = public.encrypt(key, padding.OAEP(mgf=padding.MGF1(hashes.SHA256()),
    algorithm=hashes.SHA256(), label=None))
ciphertext = AESGCM(key).encrypt(nonce, plain.getvalue(), b"RakatCounterFeedback-v1")
directory = Path("feedback-export")
directory.mkdir(exist_ok=True)
# Timelines are numeric metadata only (no text/media/device model), so they are published unencrypted for tuning.
plain_dir = Path("timeline-export")
plain_dir.mkdir(exist_ok=True)
(plain_dir / "timelines.jsonl").write_text("\n".join(json.dumps(r, ensure_ascii=False) for r in timelines) + "\n", encoding="utf-8")
(plain_dir / "analysis.md").write_text(analyze(timelines), encoding="utf-8")
(directory / "feedback.rcenc").write_bytes(b"RCF1" + len(wrapped).to_bytes(2, "big") + wrapped + nonce + ciphertext)
report = ["# Rakat Counter feedback · recent 14 UTC dates", "",
    f"- Manual feedback: {len(manual)}", f"- Opt-in diagnostics: {len(diagnostics)}", f"- Numeric timelines: {len(timelines)}"]
if versions:
    for version, count in sorted(versions.items()):
        if re.fullmatch(r"\d{2}", version):
            report.append(f"- Version {version}: {count} event(s)")
report.append("\nText and device-level diagnostics are encrypted in the downloadable review package.\n")
if summary := os.getenv("GITHUB_STEP_SUMMARY"):
    with open(summary, "a", encoding="utf-8") as f:
        f.write("\n".join(report))
print("Feedback export completed; content encrypted")
