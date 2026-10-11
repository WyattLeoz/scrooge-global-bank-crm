"""Pinned model artifact integrity, shared by preparation and runtime."""
import hashlib
import json
from pathlib import Path

REVISION = "81e025ab7a17f392f612f9d6ae4ae1dfafad7c6c"
SOURCE_FILES = ("Cue_Net/model/__init__.py", "Cue_Net/model/CueNet.py",
                "Cue_Net/model/encoder.py", "Cue_Net/model/EAM.py", "Cue_Net/model/utils.py")

SOURCE_SHA256 = {'Cue_Net/model/__init__.py': 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855', 'Cue_Net/model/CueNet.py': 'a2bf68f7064e0d7d856737e5b382b1f992d05633f4147106598beb1a97aa338b', 'Cue_Net/model/encoder.py': '0688a699bea0c7b54afa6565a6e523e18bb6c017238334274516a56271af4b86', 'Cue_Net/model/EAM.py': '22d2ee6131603b0c2f702e3bf458ee4a93fd7b1ef500f4494418f82d31ab42f7', 'Cue_Net/model/utils.py': '4d3827c23142d337bd36717f820bc12b6aa651f3610ec35c2330ac8a2ff89192'}

def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()

def verify(directory: Path) -> dict:
    manifest = json.loads((directory / "manifest.json").read_text())
    if manifest.get("sourceRevision") != REVISION or manifest.get("contractVersion") != "1":
        raise ValueError("Unsupported model artifact revision or contract")
    if manifest.get("rightsReviewed") is not True or not manifest.get("modelVersion"):
        raise ValueError("Missing model provenance or rights review")
    expected = {"weights.pt", "THIRD_PARTY_NOTICES.md", *["source/" + f for f in SOURCE_FILES],
                "LICENSES/MIT.txt", "LICENSES/LicenseRef-CMX.txt", "LICENSES/LicenseRef-TruFor.txt"}
    hashes = manifest.get("sha256", {})
    if set(hashes) != expected:
        raise ValueError("Incomplete artifact manifest")
    for name, checksum in SOURCE_SHA256.items():
        if hashes.get("source/" + name) != checksum:
            raise ValueError("Source does not match pinned revision")
    for name, checksum in hashes.items():
        path = directory / name
        if path.is_symlink() or not path.is_file() or digest(path) != checksum:
            raise ValueError("Model artifact integrity failure")
    return manifest
