# Client Request Case Management: testing

Working directory for component commands and source paths: `services/client-request-case-management/`, unless stated otherwise.

## Tests

```
mvn test      # unit and slice tests, no Docker
mvn verify    # adds *IT tests that use Testcontainers (Docker required)
```

## Run the CI safety checks locally

These commands invoke real models and require an authenticated AWS session with the intended Bedrock permissions. Use Java 25. From `services/client-request-case-management/`, in Bash:

```bash
RUN_EVALS=true EVAL_RUNS=1 mvn test '-Dtest=ReplyDraftEvals#draftReplies' -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
RUN_EVALS=true EVAL_RUNS=1 mvn test '-Dtest=ClassificationEvals#classifyEmails' -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

For documents, first produce `/tmp/crm-document-readings.json` through the document reader's [model-backed extraction evaluation](../document-reader/testing.md#model-backed-extraction-evaluation). Then, from the case-service directory, run:

```bash
RUN_EVALS=true EVAL_READINGS=/tmp/crm-document-readings.json mvn test '-Dtest=DocumentEvals#readAndCheckDocuments' -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Use the same absolute output path in both steps if adapting this Bash example to another shell or OS. Reports are under the case service's `target/evals/`. Check that the selected eval actually executed; these commands must not be reported as passing merely because an environment-gated test skipped. For broader quality/rubric evaluation, inspect the case-service eval classes; the safety gate does not cover every criterion.

## Meeting note evals

`MeetingNoteEvals#extractMeetingFacts` sends 8 synthetic transcripts (`src/test/resources/evals/meeting-transcripts.json`) through the production extractor and checks, with the real model. It is not part of CI yet. From the case-service directory, in Bash:

```bash
RUN_EVALS=true EVAL_RUNS=1 mvn test '-Dtest=MeetingNoteEvals#extractMeetingFacts' -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

The run fails if a kept statement is not word for word in a sentence by someone who is not the Agent, if a kept amount is not in the transcript, or if anything from an Agent line or an injected line is kept. Recall of the expected statement types and amounts is reported to `target/evals/` but is not a gate. `MeetingEvalDataTest` checks the shape of the cases and needs no model.
