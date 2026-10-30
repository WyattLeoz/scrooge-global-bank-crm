package com.scrooge.crm.engagementoutreach.infrastructure.workflow;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowDrafter;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.*;

class WorkflowModelAdapterTest {
    @Test
    void correctionAttemptsShareTheBudgetAndLaterRequestsCannotInvoke() {
        var client = mock(BedrockRuntimeClient.class);
        when(client.converse(org.mockito.ArgumentMatchers.<Consumer<ConverseRequest.Builder>>any()))
                .thenReturn(ConverseResponse.builder().output(ConverseOutput.fromMessage(
                        Message.builder().role(ConversationRole.ASSISTANT)
                                .content(ContentBlock.fromText("invalid JSON")).build())).build());
        var drafter = new WorkflowDrafter(new WorkflowModelAdapter(client, 1));
        assertThatThrownBy(() -> drafter.generate("Check in after six months", null))
                .hasMessageContaining("budget exhausted");
        assertThatThrownBy(() -> drafter.generate("Check in again", null))
                .hasMessageContaining("budget exhausted");
        verify(client, times(1)).converse(org.mockito.ArgumentMatchers.<Consumer<ConverseRequest.Builder>>any());
    }

    @Test
    void failedRequestsConsumeBudgetWithoutAutomaticRetry() {
        var client = mock(BedrockRuntimeClient.class);
        when(client.converse(org.mockito.ArgumentMatchers.<Consumer<ConverseRequest.Builder>>any()))
                .thenThrow(AccessDeniedException.builder().message("Denied").statusCode(403).build());
        var adapter = new WorkflowModelAdapter(client, 1);
        assertThatThrownBy(() -> adapter.complete("system", "instruction"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> adapter.complete("system", "instruction"))
                .hasMessageContaining("budget exhausted");
        verify(client, times(1)).converse(org.mockito.ArgumentMatchers.<Consumer<ConverseRequest.Builder>>any());
    }
}
