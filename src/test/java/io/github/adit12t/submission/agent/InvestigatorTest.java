package io.github.adit12t.submission.agent;

import io.github.adit12t.submission.domain.Model.*;
import io.github.adit12t.submission.rules.Checklist;
import io.github.adit12t.submission.store.SubmissionStore;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolCallLimitBehavior;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Drives the real tool loop of Spring AI with a scripted model, so the result is exact and free. */
class InvestigatorTest {
    private static final ToolCallingManager LIMITED = ToolCallingManager.builder().maxTotalToolCalls(12).onLimitExceeded(ToolCallLimitBehavior.RETURN_ERROR_RESPONSE).build();
    private final Deque<AssistantMessage> script = new ArrayDeque<>();
    private final List<Prompt> seen = new ArrayList<>();
    private final Doc doc = new Doc(UUID.randomUUID(), UUID.randomUUID(), "profile.pdf", DocKind.APPLICATION, 1, List.of("Crew size   48\nUnits on the road   9"), List.of());
    private final List<Gap> gaps = List.of(new Gap("MISSING_FIELD", "employee_count", true, "How many employees?", ""));

    private SubAgents agents() throws Exception {
        ChatModel model = new ChatModel() {
            @Override
            public ChatOptions getOptions() { return ToolCallingChatOptions.builder().build(); }

            @Override
            public ChatResponse call(Prompt p) {
                seen.add(p);
                return new ChatResponse(List.of(new Generation(script.removeFirst())));
            }
        };
        var beans = new StaticListableBeanFactory();
        beans.addBean("model", model);
        var checklist = new Checklist(JsonMapper.builder().build());
        return new SubAgents(new ModelClient(beans.getBeanProvider(ChatModel.class), LIMITED, mock(SubmissionStore.class)), new PatternExtractor(checklist), checklist, new Skill());
    }

    private static AssistantMessage tool(String name, String arguments) {
        return AssistantMessage.builder().content("").toolCalls(List.of(new AssistantMessage.ToolCall("1", "function", name, arguments))).build();
    }

    @Test
    void searchesTheDocumentsAndReturnsAValueWithItsQuote() throws Exception {
        script.add(tool("read_skill_reference", "{\"name\":\"synonyms\"}"));
        script.add(tool("search_documents", "{\"words\":\"employees headcount crew\"}"));
        script.add(new AssistantMessage("{\"items\":[{\"field\":\"employee_count\",\"value\":\"48\",\"document\":\"profile.pdf\",\"page\":1,\"quote\":\"Crew size 48\"}]}"));
        var hits = agents().investigate(doc.submissionId(), List.of(doc), gaps);
        assertThat(hits).hasSize(1);
        assertThat(hits.getFirst().candidate().value()).isEqualTo("48");
        assertThat(toolResults()).anyMatch(r -> r.contains("headcount")).anyMatch(r -> r.contains("Crew size"));
    }

    @Test
    void ignoresFieldsThatNobodyAskedFor() throws Exception {
        script.add(new AssistantMessage("{\"items\":[{\"field\":\"fein\",\"value\":\"12-3456789\",\"document\":\"profile.pdf\",\"page\":1,\"quote\":\"x\"}]}"));
        assertThat(agents().investigate(doc.submissionId(), List.of(doc), gaps)).isEmpty();
    }

    @Test
    void aBrokenModelAnswerMeansNoAnswerAndNotAFailure() throws Exception {
        for (int i = 0; i < 8; i++) script.add(new AssistantMessage("I could not find it, sorry."));
        assertThat(agents().investigate(doc.submissionId(), List.of(doc), gaps)).isEmpty();
    }

    @Test
    void anEndlessToolLoopStops() throws Exception {
        for (int i = 0; i < 30; i++) script.add(tool("search_documents", "{\"words\":\"crew\"}"));
        script.add(new AssistantMessage("{\"items\":[]}"));
        assertThat(agents().investigate(doc.submissionId(), List.of(doc), gaps)).isEmpty();
        assertThat(toolResults().stream().filter(r -> r.contains("Crew size")).count()).isEqualTo(12);
    }

    private List<String> toolResults() {
        List<String> out = new ArrayList<>();
        for (Message m : seen.getLast().getInstructions()) if (m instanceof ToolResponseMessage t) t.getResponses().forEach(r -> out.add(r.responseData()));
        return out;
    }
}
