# Notetaker transcription

Java/Spring Boot service that turns the meeting notetaker bot's audio into words with Amazon Transcribe in Singapore (`ap-southeast-1`). The bot is a self-hosted [Vexa](https://github.com/Vexa-ai/vexa) bot. It expects an OpenAI-compatible (Whisper-style) transcription server, so this service speaks that interface and forwards each request to Transcribe. Vexa's hosted transcription and any speech service outside Singapore are never used.

**Status:** a preview. Dev runs it on Fargate, 2 tasks across both AZs that scale out on CPU, while Infrastructure Operations' `enable_notetaker` is on, which it is by default (see [cloud setup](../../cloud/setup.md#optional-integrations)). Its tests use fakes, and it has not yet transcribed a real meeting.

## How a request flows

1. For each speaker in a Google Meet call, the bot collects that speaker's audio. Every 4 seconds it sends the part that isn't settled yet (2 to 20 seconds) as `POST /v1/audio/transcriptions`, over HTTPS (see [HTTPS](#https)). Dev sets both numbers (`BOT_SPEAKER_SUBMIT_INTERVAL_SEC`, `BOT_SPEAKER_MAX_BUFFER_SEC`); Vexa's defaults are 2 and 30.
2. The service checks the bearer token, reads the WAV (mono, 16-bit PCM, 8–48 kHz, at most 2 minutes) and maps the language: the bot's `en` becomes Transcribe's `en-GB`, as for Debrief: Transcribe has no Singapore English.
3. It opens one Transcribe streaming session for that window and sends the samples in 100 ms chunks, without waiting for real time. Transcribe's guide asks for real-time pacing only because of signing on streams over 5 minutes, and the bot waits at most 30 seconds.
4. It keeps Transcribe's final results only and answers in Whisper's `verbose_json` shape: segments with word times and confidences.

Nothing is written to disk. Multipart parts stay in memory, and the audio and words are dropped when the answer is sent. Logs carry only error types, durations and how many seconds of audio were sent, never words.

## Cost

Transcribe streaming is billed per second of audio sent, with no minimum per request ([pricing](https://aws.amazon.com/transcribe/pricing/)). This service opens one stream per window, but the bot sends each speaker's window that isn't settled yet again until two transcripts in a row agree. So each second of speech is billed more than once. Dev halves the requests from Vexa's defaults by sending every 4 seconds instead of 2 and settling by 20 seconds instead of 30. That suits the CRM, which reads a transcript only after the call. A cache here wouldn't help: the bot needs a fresh transcript of each longer window to know when words have settled. The saved Logs Insights query `scrooge-crm-dev/notetaker-audio-seconds-billed` sums the `audio_seconds` lines per minute. [The real-call check](../../cloud/operations.md#check-the-notetaker-in-a-real-call) turns that into the repeat factor. It has not been measured yet. Each window is also transcribed on its own, without the words around it, so words where windows meet can come out worse.

## HTTPS

In dev the service serves HTTPS only, on 8443, from the `tls` profile (`application-tls.yml`). The certificate and its key arrive as PEM text in `TLS_CERTIFICATE` and `TLS_PRIVATE_KEY` from Secrets Manager (`scrooge-crm-dev/runtime/notetaker-transcription-tls`).

- **The certificate.** Terraform makes it for `notetaker-transcription.crm.local` alone. It is self-signed and not a CA, and an apply in its last 30 days replaces it.
- **Who trusts it.** Vexa trusts that one certificate: its bots through `NODE_EXTRA_CA_CERTS`, and its meeting API, which checks the service before sending a bot, through `SSL_CERT_FILE` (the public CAs plus this one).
- **Who can reach it.** Only Vexa's security group reaches port 8443.
- **The token.** The bearer token still guards every request; HTTPS keeps it and the audio off the wire in plain text.

Without the profile, as when run locally, the service answers plain HTTP on 8080.

## API

`POST /v1/audio/transcriptions`, `multipart/form-data`, with `Authorization: Bearer <TRANSCRIPTION_TOKEN>`.

| Part | Use |
|---|---|
| `file` | WAV: mono 16-bit PCM, 8000–48000 Hz, up to 120 seconds (4 MB). Required. |
| `response_format` | `json` (the default, `{"text": …}`), `verbose_json` or `text`. Others are refused with a 400 that names the format. |
| `language` | A two-letter code listed in `notetaker-transcription.languages` (`en`, `zh`), or a Transcribe code listed there. Blank uses the default. |
| `model`, `prompt`, `timestamp_granularities`, `max_speech_duration_s`, `min_silence_duration_ms` | Accepted and not used. Transcribe picks its own model and always gives word times. |

`verbose_json`:

```json
{"task":"transcribe","language":"en","duration":2.0,"text":"See you Friday.",
 "segments":[{"id":0,"start":0.3,"end":1.1,"text":"See you Friday.",
   "words":[{"word":"See","start":0.3,"end":0.5,"probability":0.99}]}]}
```

There are no Whisper scores (`avg_logprob`, `no_speech_prob`, `compression_ratio`), so the bot's low-confidence filter keeps every segment.

Errors use OpenAI's shape, `{"error":{"message":…,"type":…}}`. The bot retries 429 and 5xx and gives up on other 4xx:

| Status | When |
|---|---|
| 400 | Not a WAV, the wrong encoding, too long, a language not offered, or Transcribe refused the audio |
| 401 | Missing or wrong token |
| 413 | Over 4 MB |
| 429 | Transcribe's stream limit was reached (`LimitExceededException`) |
| 503 | Transcribe failed, could not be reached, or took over 25 seconds |

`GET /actuator/health` (and `/liveness`, `/readiness`) needs no token.

Logs say how each window ended, never what was said. Each transcribed window logs one line ending `audio_seconds <seconds>`, each 503 logs `Answered 503`, and each Transcribe failure or timeout logs `Transcribe failed` or `Transcribe took over`. Dev's notetaker dashboard and alarms count these lines (see [cloud setup](../../cloud/setup.md#optional-integrations)), so keep their wording.

## Settings

| Property | Environment | Default | Notes |
|---|---|---|---|
| `notetaker-transcription.token` | `TRANSCRIPTION_TOKEN` | none | Required. The same value is the bot's `TRANSCRIPTION_SERVICE_TOKEN`. |
| `notetaker-transcription.region` | `TRANSCRIBE_REGION` | `ap-southeast-1` | Any other region refuses to start. |
| `notetaker-transcription.default-language` | `TRANSCRIBE_DEFAULT_LANGUAGE` | `en-GB` | Used when the bot sends no language. |
| `notetaker-transcription.languages` | | `en: en-GB`, `zh: zh-CN` | The languages offered. |
| `notetaker-transcription.timeout` | | `25s` | Under the bot's own 30 seconds. |

AWS credentials come from the default chain: the ECS task role in AWS, or your own session locally. The role needs `transcribe:StartStreamTranscription` only.

## Run locally

From `services/notetaker-transcription/`, with Java 25 and an AWS session that may use Transcribe in Singapore:

```bash
TRANSCRIPTION_TOKEN=local-token mvn spring-boot:run
```

Then point a Vexa install at it: `TRANSCRIPTION_SERVICE_URL=http://host.docker.internal:8080` and `TRANSCRIPTION_SERVICE_TOKEN=local-token` in Vexa's `.env`. That sends real audio to Transcribe in Singapore under your session.

## Tests

From `services/notetaker-transcription/`:

```bash
mvn test      # unit and WebMvc tests
mvn verify    # adds the integration tests: the whole app over HTTP, with the bot's exact multipart request
```

The integration tests replace Transcribe with a mock, so they need no AWS access and don't prove that Transcribe answers. A live check needs a Vexa install and a real call (see [Client Memory's notetaker](../client-request-case-management/README.md#notetaker)).
