# Notetaker transcription

Java/Spring Boot service that answers the meeting notetaker bot's speech-to-text calls (`POST /v1/audio/transcriptions`, the OpenAI-compatible shape the bot speaks) by streaming the audio to Amazon Transcribe in Singapore. It stores and logs no audio and no words.

See the [service documentation](../../docs/services/notetaker-transcription/README.md) for how it works, its settings and its checks.
