# Document reader

Python Lambda that reads S3 documents through Bedrock into fixed fields. SQS carries requests/results; the calling service applies business checks. Extraction does not prove document authenticity.

## Safety

- The file goes to the model as data, never as instructions, and without its file name.
- The answer is checked, not trusted: a wrong shape is asked for once more, then the read fails.
- Identity card and passport numbers the model writes anyway are masked before the result leaves the Lambda.
- Only failure types are logged, never document content.

## Component details

A Lambda that reads documents clients send (bills, statements, ID cards, certificates) into fixed fields, with a
Bedrock model (Amazon Nova Pro). It only reads: whether a document is good enough is decided by the service that asked,
from these fields. Client requests uses it for email attachments. Client Management identity review remains a separate manual workflow.

## Guides

- [Setup](setup.md)
- [API and integrations](api.md)
- [Testing](testing.md)
