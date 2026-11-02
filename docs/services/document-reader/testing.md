# Document Reader: testing

The unit-test command below runs from the repository root; the model-evaluation command explicitly runs from `lambdas/document-reader/`.

## Run the tests

```bash
cd lambdas/document-reader && python3 -m unittest discover -s tests -v
```

## Model-backed extraction evaluation

From `lambdas/document-reader/`, in the intended Python environment with `boto3` installed and an authenticated AWS session, run:

```bash
python evals/read_documents.py --out /tmp/crm-document-readings.json
```

This reads the synthetic document fixtures with the real model and checks that identity numbers do not leave the reader. Identity card cases are read the way onboarding reads them; only their `identityNumberStatus` is printed and written, never the number. The unit tests include `tests/test_nric.py`, which runs Client Management's shared NRIC/FIN vectors (`services/client-management/src/test/resources/nric-vectors.json`). Preserve the output path for the case service's separate document-check evaluation. Extraction alone does not establish that downstream business checks passed; record the revision, model and actual execution results.
