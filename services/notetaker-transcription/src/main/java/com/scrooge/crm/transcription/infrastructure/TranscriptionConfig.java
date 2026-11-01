package com.scrooge.crm.transcription.infrastructure;

import com.scrooge.crm.transcription.domain.SpeechToTextPort;
import com.scrooge.crm.transcription.domain.TranscriptionService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.transcribestreaming.TranscribeStreamingAsyncClient;

@Configuration
@EnableConfigurationProperties(TranscriptionProperties.class)
class TranscriptionConfig {

    /** The task role's credentials; no keys are configured. */
    @Bean(destroyMethod = "close")
    TranscribeStreamingAsyncClient transcribe(TranscriptionProperties properties) {
        return TranscribeStreamingAsyncClient.builder()
            .region(Region.of(properties.region()))
            .credentialsProvider(DefaultCredentialsProvider.builder().build())
            .build();
    }

    @Bean
    SpeechToTextPort speechToText(TranscribeStreamingAsyncClient transcribe, TranscriptionProperties properties) {
        return new TranscribeStreamingAdapter(transcribe, properties.timeout());
    }

    @Bean
    TranscriptionService transcriptionService(SpeechToTextPort speech, TranscriptionProperties properties) {
        return new TranscriptionService(speech, properties.defaultLanguage(), properties.languages());
    }
}
