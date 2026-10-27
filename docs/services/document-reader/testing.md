# Document Reader: testing

The unit-test command below runs from the repository root; the model-evaluation command explicitly runs from `services/document-reader/`.

## Run the tests

```bash
cd services/document-reader && python3 -m unittest discover -s tests -v
```

## Model-backed extraction evaluation

From `services/document-reader/`, in the intended Python environment with `boto3` installed and an authenticated AWS session, run:

```bash
python evals/read_documents.py --out /tmp/crm-document-readings.json
```

This reads the synthetic document fixtures with the real model and checks that identity numbers do not leave the reader. Preserve the output path for the case service's separate document-check evaluation. Extraction alone does not establish that downstream business checks passed; record the revision, model and actual execution results.
