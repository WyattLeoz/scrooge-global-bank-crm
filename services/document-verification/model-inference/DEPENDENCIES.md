# Runtime dependencies

Direct dependencies are pinned in requirements.txt for Python 3.11. Transitive versions are not locked yet; generate a platform-specific lock/SBOM and run the container vulnerability scan before deployment. These are a compatibility baseline, not a claim that these versions are the newest or vulnerability free.

| Package | Upstream license |
| --- | --- |
| PyTorch, torchvision | BSD-3-Clause |
| NumPy | BSD-3-Clause |
| Pillow | HPND (PIL Software License) |
| timm | Apache-2.0; individual model notices may also apply |
| FastAPI, Starlette | MIT |
| Uvicorn | BSD-3-Clause |

Installed wheel metadata includes these licenses and must remain in distributed images. Torch 2.13.0 and torchvision 0.28.0 are the matching pair listed in https://pytorch.org/get-started/previous-versions/. CUDA libraries have their own retained terms; no NVIDIA driver is bundled. Upstream model rights and bundled license texts are described in ../THIRD_PARTY_NOTICES.md.

The security refresh pins Pillow 12.3.0, FastAPI 0.143.0 and Starlette 1.7.0. Patched pip/setuptools/wheel are pinned in packaging-tools.txt for construction. After dependency validation, pip and wheel are removed from the runtime image, including pip's vulnerable vendored packages. Patched setuptools remains because PyTorch declares it as a dependency. The Python 3.11 base explicitly selects Debian trixie. A bookworm candidate introduced two additional critical OS findings and was not retained. Container scans and SBOMs record remaining findings; no claim of a vulnerability-free image is made.

Docker builds install PyTorch/torchvision from their official CPU wheel index by default, matching the tester's CPU endpoint. Use `--build-arg PYTORCH_INDEX_URL=https://download.pytorch.org/whl/cu126` for a CUDA 12.6 image before using a GPU device. CPU and CUDA builds use the same model architecture and converted weights.
