# AI evaluation

The [root README](../../README.md#evals-for-the-ai-features) describes the product's evaluation coverage. Keep automated safety checks separate from model-quality judgements and from live acceptance.

| Feature | Evaluation focus | Guide |
| --- | --- | --- |
| Draft reply | Safety checks, paraphrased inputs, prompt injection and judge calibration | [Case service](../services/client-request-case-management/testing.md) |
| Classification | Labelled emails; disputes must not become general enquiries | [Case service](../services/client-request-case-management/testing.md) |
| Document reading | Synthetic documents; no false passing check | [Document reader](../services/document-reader/testing.md) |
| Meeting notes | Synthetic transcripts; every kept quote and amount must be in the transcript, and nothing from an Agent or injected line | [Case service](../services/client-request-case-management/testing.md#meeting-note-evals) |
| Ask the lake | Repeated answer checks, SQL grounding, rubric judge and Root Admin triage into saved eval cases | [Lake exporter](../services/lake-exporter/testing.md#evals) |

[CI](../../.github/workflows/ci.yml) runs the Draft reply, classification and document safety jobs for relevant changes on same-repository pull requests. Inspect those jobs for the exact model, environment, command and artifact configuration; do not assume ordinary unit tests call the real model.

Run deterministic code checks first. Identify model-backed runs explicitly, retain their input/configuration and report failure categories. Judge agreement requires reference labels; generated labels must not be described as human calibration. Historical scores and timings are not a fresh run of the current revision.
