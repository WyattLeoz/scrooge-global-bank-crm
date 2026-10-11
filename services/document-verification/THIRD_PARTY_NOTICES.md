# Third-party notices and model provenance

Upstream: https://github.com/ZeqinYu/ICCV-DeepID2025-Sunlight
Reviewed revision: `81e025ab7a17f392f612f9d6ae4ae1dfafad7c6c`.

Upstream license texts are retained verbatim under `model-inference/LICENSES/`:

| Component / notice | Stated terms | Attribution |
| --- | --- | --- |
| Upstream serving wrapper (`src/main.py`, `src/model.py`) | SPDX MIT | Copyright 2025 Idiap Research Institute; contributors Amir Mohammadi and Samuel Neugber |
| LicenseRef-CMX | MIT | Copyright 2022 Huayao Liu |
| LicenseRef-TruFor | Informational/nonprofit use; industrial/profit use requires authorization | GRIP-UNINA, University Federico II of Naples |
| CueNet architecture files / released weights | No explicit per-file/checkpoint license grant identified in the inspected revision | Obtain clarification from the authors; do not infer MIT from the wrapper |

No upstream model source or weights are vendored into this repository. Artifact preparation copies source from a separately obtained upstream checkout only after explicit rights-review acknowledgment. That acknowledgment is an operator assertion, not a license grant. Resolve applicable model/weight terms before distribution or deployment. Keep this notice and all upstream license texts with every artifact and container using that code.

Our wrapper follows the upstream RGB normalization and first localization output semantics; this does not transfer upstream licensing to our implementation. Standard runtime dependencies retain their respective licenses in their installed packages. See model-inference/DEPENDENCIES.md and pom.xml for the pinned direct dependencies. Container images must retain dependency metadata and notices; generate an SBOM as part of deployment/image publishing.

Application dependencies and the retained Apache Maven wrapper license/notice are listed in [DEPENDENCIES.md](DEPENDENCIES.md).
