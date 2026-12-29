package io.github.adit12t.submission.agent;

import io.github.adit12t.submission.store.SubmissionStore;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * The one door to the model. It records the tokens, the time and the outcome of each call. When there is no model, or the
 * model fails, it returns empty and the caller uses its plain-code path. A model failure never stops a submission.
 */
@Component
public class ModelClient {
    private static final Logger log = LoggerFactory.getLogger(ModelClient.class);
    private final ChatClient chat;
    private final SubmissionStore store;

    /** The tool manager comes from Spring, so that the limits in application.yaml apply to the tool loop. */
    public ModelClient(ObjectProvider<ChatModel> model, ToolCallingManager tools, SubmissionStore store) {
        ChatModel m = model.getIfAvailable();
        this.chat = m == null ? null : ChatClient.builder(m, ObservationRegistry.NOOP, null, null, ToolCallingAdvisor.builder().toolCallingManager(tools)).build();
        this.store = store;
    }

    public boolean available() { return chat != null; }

    /** The text goes in as messages, not as a template, so braces in a broker's document have no effect. */
    public <T> Optional<T> ask(UUID submission, String agent, String system, String user, Class<T> type, Object... tools) {
        if (chat == null) return Optional.empty();
        long start = System.nanoTime();
        try {
            var request = chat.prompt().messages(new SystemMessage(system), new UserMessage(user));
            if (tools.length > 0) request = request.tools(tools);
            // Without tools, the provider must follow the JSON schema, so a second try would only repeat a cut answer.
            var reply = tools.length == 0
                    ? request.call().responseEntity(new PartialJson<>(type), ChatClient.EntityParamSpec::useProviderStructuredOutput)
                    : request.call().responseEntity(type, ChatClient.EntityParamSpec::validateSchema);
            record(submission, agent, reply.response(), start, "ok");
            return Optional.ofNullable(reply.entity());
        } catch (RuntimeException e) {
            log.warn("agent {} failed for {}: {}", agent, submission, e.getClass().getSimpleName());
            store.step(submission, agent, "unknown", 0, 0, ms(start), "failed: " + e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private void record(UUID submission, String agent, ChatResponse r, long start, String outcome) {
        Usage u = r == null ? null : r.getMetadata().getUsage();
        store.step(submission, agent, r == null ? "unknown" : String.valueOf(r.getMetadata().getModel()),
                u == null || u.getPromptTokens() == null ? 0 : u.getPromptTokens(),
                u == null || u.getCompletionTokens() == null ? 0 : u.getCompletionTokens(), ms(start), outcome);
    }

    private static long ms(long start) { return (System.nanoTime() - start) / 1_000_000; }
}
