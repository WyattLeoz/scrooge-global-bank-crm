package com.scrooge.crm.clientrequest.evals;

import java.time.Duration;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;

/**
 * The judge's model on Bedrock, at temperature 0 so a verdict does not change between runs. Current
 * Claude models reject a temperature and think before answering, so for them none is sent and the token
 * limit leaves room for the thinking. Only the answer's text blocks are returned.
 *
 * <p>Amazon Nova Pro by default, because it is the strongest model this account can call: Claude and
 * other third-party models need a one-time AWS Marketplace subscription that the account is not allowed
 * to make. Nova Pro is the drafter's own family, which can make a judge lenient on its sibling's
 * writing; {@code JudgeCalibration} measures that. Once a Claude model is subscribed, set
 * EVAL_JUDGE_MODEL_ID (for example global.anthropic.claude-opus-5-5) to use it.
 */
public final class BedrockJudgeModel implements BinaryOperator<String>, AutoCloseable {

    public static final String DEFAULT_MODEL = "apac.amazon.nova-pro-v1:0";
    private static final int MAX_TOKENS = 4000;

    private final BedrockRuntimeClient client;
    private final String modelId;

    public BedrockJudgeModel(String modelId, String region) {
        this.modelId = modelId;
        this.client = BedrockRuntimeClient.builder()
            .region(Region.of(region))
            .httpClient(UrlConnectionHttpClient.builder().socketTimeout(Duration.ofSeconds(120)).build())
            .overrideConfiguration(ClientOverrideConfiguration.builder().apiCallTimeout(Duration.ofSeconds(180)).build())
            .build();
    }

    public static BedrockJudgeModel fromEnvironment() {
        return new BedrockJudgeModel(System.getenv().getOrDefault("EVAL_JUDGE_MODEL_ID", DEFAULT_MODEL),
            System.getenv().getOrDefault("EVAL_REGION", "ap-southeast-1"));
    }

    public String modelId() {
        return modelId;
    }

    @Override
    public String apply(String systemPrompt, String userMessage) {
        ConverseResponse response = client.converse(request -> request
            .modelId(modelId)
            .system(SystemContentBlock.fromText(systemPrompt))
            .messages(Message.builder().role(ConversationRole.USER).content(ContentBlock.fromText(userMessage)).build())
            .inferenceConfig(config -> {
                config.maxTokens(MAX_TOKENS);
                if (!modelId.contains("anthropic")) {
                    config.temperature(0f);
                }
            }));
        return response.output().message().content().stream()
            .map(ContentBlock::text)
            .filter(text -> text != null)
            .collect(Collectors.joining());
    }

    @Override
    public void close() {
        client.close();
    }
}
