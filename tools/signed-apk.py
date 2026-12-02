"""Reconstruct a signed release from the immutable CI build and its public signature."""
import base64
import hashlib
import json
import pathlib
import sys
import zipfile
import zlib


def digest(data):
    return hashlib.sha256(data).hexdigest()


def central_directory(path):
    with zipfile.ZipFile(path) as apk:
        return apk.start_dir


def package(patch, unsigned_path, signed_path, run):
    unsigned = unsigned_path.read_bytes()
    signed = signed_path.read_bytes()
    start = central_directory(unsigned_path)
    if signed[:start] != unsigned[:start]:
        raise ValueError("Signing changed APK payload. Preserve alignment and disable V1 signing.")
    signature = base64.b64encode(zlib.compress(signed[start:], 9)).decode("ascii")
    patch.write_text(json.dumps({"run": int(run), "unsigned": digest(unsigned),
        "signed": digest(signed), "tail": signature}, separators=(",", ":")) + "\n")


def restore(patch, unsigned_path, signed_path):
    spec = json.loads(patch.read_text())
    unsigned = unsigned_path.read_bytes()
    if digest(unsigned) != spec["unsigned"]:
        raise ValueError("CI build digest differs from the signed source")
    tail = zlib.decompress(base64.b64decode(spec["tail"], validate=True))
    signed = unsigned[:central_directory(unsigned_path)] + tail
    if digest(signed) != spec["signed"]:
        raise ValueError("Reconstructed APK digest differs from the signed release")
    signed_path.write_bytes(signed)


command, patch, unsigned, signed, *run = sys.argv[1:]
paths = map(pathlib.Path, (patch, unsigned, signed))
if command == "package":
    package(*paths, *run)
elif command == "restore":
    restore(*paths)
else:
    raise ValueError("Expected package or restore")
