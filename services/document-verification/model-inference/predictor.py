"""CueNet localization adapter; no upstream serving code is copied."""
import base64
import io
import sys
from pathlib import Path
import numpy as np
import torch
from PIL import Image
from artifact import verify

MAX_BYTES = 5 * 1024 * 1024
MAX_PIXELS = 4_000_000
Image.MAX_IMAGE_PIXELS = MAX_PIXELS


def decode_image(data: bytes, content_type: str) -> Image.Image:
    if not data or len(data) > MAX_BYTES:
        raise ValueError("Image byte limit exceeded")
    with Image.open(io.BytesIO(data)) as image:
        expected = {"image/jpeg": "JPEG", "image/png": "PNG"}.get(content_type)
        if not expected or image.format != expected or getattr(image, "n_frames", 1) != 1:
            raise ValueError("Expected a single JPEG or PNG image")
        width, height = image.size
        if min(width, height) < 64 or max(width, height) > 4096 or width * height > MAX_PIXELS:
            raise ValueError("Image dimensions exceed supported limits")
        # No EXIF rotation: coordinates refer to original encoded pixel dimensions.
        image.load()
        return image.convert("RGB")


class Predictor:
    def __init__(self, directory: Path, device: str = "auto"):
        self.manifest = verify(directory)
        self.device = ("cuda" if torch.cuda.is_available() else "cpu") if device == "auto" else device
        if self.device not in ("cpu", "cuda") or (self.device == "cuda" and not torch.cuda.is_available()):
            raise ValueError("Requested inference device is unavailable")
        sys.path.insert(0, str(directory / "source"))
        from Cue_Net.model.CueNet import CueNet
        model = CueNet(backbone="backbone", num_classes=1, pretrained=False)
        # Upstream pretrained=True replaces this unused classifier with a 1-output layer.
        # Match that checkpoint architecture before strictly loading every parameter.
        model.backbone.head = torch.nn.Linear(model.backbone.dims[-1], 1)
        state = torch.load(directory / "weights.pt", map_location="cpu", weights_only=True)
        model.load_state_dict(state, strict=True)
        self.model = model.to(self.device).eval()

    def predict(self, data: bytes, content_type: str) -> dict:
        image = decode_image(data, content_type)
        pixels = np.asarray(image, dtype=np.float32) / 255.0
        pixels = (pixels - np.array([.485, .456, .406], dtype=np.float32)) / np.array([.229, .224, .225], dtype=np.float32)
        batch = torch.from_numpy(pixels.transpose(2, 0, 1).copy()).unsqueeze(0).to(self.device)
        with torch.inference_mode():
            output = self.model(batch)[0]
        scores = output.detach().float().cpu().numpy()
        if scores.shape != (1, 1, image.height, image.width) or not np.isfinite(scores).all() or scores.min() < 0 or scores.max() > 1:
            raise ValueError("Invalid localization output")
        scores = scores[0, 0]
        flagged = scores > .5
        buffer = io.BytesIO()
        Image.fromarray(flagged.astype(np.uint8) * 255).save(buffer, format="PNG")
        return {"contractVersion": "1", "modelVersion": self.manifest["modelVersion"],
                "sourceRevision": self.manifest["sourceRevision"],
                "checkpointSha256": self.manifest["sha256"]["weights.pt"],
                "width": image.width, "height": image.height, "threshold": .5,
                "maxTamperingScore": float(scores.max()), "flaggedFraction": float(flagged.mean()),
                "maskEncoding": "png-base64", "maskWhiteMeans": "flagged",
                "maskPngBase64": base64.b64encode(buffer.getvalue()).decode("ascii")}
