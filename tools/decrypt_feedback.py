"""Decrypt a review package locally using the project owner's private export key."""
from pathlib import Path
import sys

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

if len(sys.argv) != 4:
    raise SystemExit("Usage: decrypt_feedback.py feedback.rcenc private.pem output.zip")
source, keyfile, output = map(Path, sys.argv[1:])
data = source.read_bytes()
if data[:4] != b"RCF1":
    raise SystemExit("Unknown feedback package")
size = int.from_bytes(data[4:6], "big")
end = 6 + size
key = serialization.load_pem_private_key(keyfile.read_bytes(), password=None)
secret = key.decrypt(data[6:end], padding.OAEP(mgf=padding.MGF1(hashes.SHA256()),
    algorithm=hashes.SHA256(), label=None))
plain = AESGCM(secret).decrypt(data[end:end + 12], data[end + 12:], b"RakatCounterFeedback-v1")
with output.open("xb") as file:
    file.write(plain)
