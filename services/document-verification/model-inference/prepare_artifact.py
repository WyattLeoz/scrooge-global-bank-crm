"""Offline preparation. Never import an untrusted model or unpickle untrusted weights."""
import argparse
import json
import shutil
import subprocess
from pathlib import Path
from artifact import REVISION, SOURCE_FILES, digest, verify


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--checkpoint", type=Path, required=True)
    parser.add_argument("--checkpoint-sha256", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--model-version", required=True)
    parser.add_argument("--acknowledge-source-and-weight-rights", action="store_true", required=True)
    parser.add_argument("--trust-legacy-checkpoint", action="store_true",
                        help="Explicitly permit pickle code execution for a trusted original checkpoint only")
    args = parser.parse_args()
    revision = subprocess.check_output(["git", "-C", str(args.upstream), "rev-parse", "HEAD"], text=True).strip()
    if revision != REVISION or digest(args.checkpoint) != args.checkpoint_sha256.lower():
        raise ValueError("Source revision or checkpoint checksum mismatch")
    # Compare file bytes to the pinned commit, not just HEAD of a potentially dirty checkout.
    source = args.upstream / "CueNet-docker/src"
    if not args.model_version.strip():
        raise ValueError("Model version must be nonempty")
    for name in SOURCE_FILES:
        committed = subprocess.check_output(["git", "-C", str(args.upstream), "show",
                                           f"{REVISION}:CueNet-docker/src/{name}"])
        if (source / name).read_bytes() != committed:
            raise ValueError("Modified upstream model source")
    if args.output.exists():
        raise ValueError("Output must be a new directory")
    import torch
    checkpoint = torch.load(args.checkpoint, map_location="cpu",
                            weights_only=not args.trust_legacy_checkpoint)
    state = checkpoint.get("model_state_dict", checkpoint) if isinstance(checkpoint, dict) else None
    if not isinstance(state, dict) or not state or not all(
        isinstance(key, str) and isinstance(value, torch.Tensor) for key, value in state.items()
    ) or not any(key.startswith("backbone.") for key in state):
        raise ValueError("Expected full localization model tensor state, including backbone")
    args.output.mkdir(parents=True)
    for name in SOURCE_FILES:
        dest = args.output / "source" / name
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source / name, dest)
    # Our retained notices must accompany the model artifact.
    here = Path(__file__).resolve().parent
    shutil.copytree(here / "LICENSES", args.output / "LICENSES")
    shutil.copyfile(here.parent / "THIRD_PARTY_NOTICES.md", args.output / "THIRD_PARTY_NOTICES.md")
    torch.save(dict(state), args.output / "weights.pt")
    hashes = {str(p.relative_to(args.output)): digest(p) for p in args.output.rglob("*") if p.is_file()}
    manifest = {"contractVersion": "1", "sourceRevision": REVISION,
                "modelVersion": args.model_version, "rightsReviewed": True,
                "originalCheckpointSha256": args.checkpoint_sha256.lower(), "sha256": hashes}
    (args.output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    verify(args.output)
    from predictor import Predictor
    Predictor(args.output, device="cpu")  # Strict architecture/state compatibility check; no inference.
    print("Prepared pinned artifact; original pickle is not used at runtime.")

if __name__ == "__main__":
    main()
