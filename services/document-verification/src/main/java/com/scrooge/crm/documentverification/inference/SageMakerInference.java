package com.scrooge.crm.documentverification.inference;

import com.scrooge.crm.documentverification.application.Ports;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.sagemakerruntime.SageMakerRuntimeClient;
import software.amazon.awssdk.services.sagemakerruntime.model.InvokeEndpointRequest;
import tools.jackson.databind.json.JsonMapper;

@Component @Profile("!dev")
public class SageMakerInference implements Ports.Inference {
    private final SageMakerRuntimeClient runtime;
    private final String endpoint;
    private final JsonMapper json;
    public SageMakerInference(SageMakerRuntimeClient runtime, @Value("${DOCUMENT_MODEL_ENDPOINT}") String endpoint, JsonMapper json) {
        this.runtime = runtime; this.endpoint = endpoint; this.json = json;
    }
    @SuppressWarnings("unchecked")
    public Map<String,Object> analyze(byte[] image, String type) {
        var result = runtime.invokeEndpoint(InvokeEndpointRequest.builder().endpointName(endpoint).contentType(type)
            .accept("application/json").body(SdkBytes.fromByteArray(image)).build());
        return json.readValue(result.body().asByteArray(), Map.class);
    }
}
