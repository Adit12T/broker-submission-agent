package io.github.adit12t.submission;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * @param trustedClients OAuth clients through which a person may approve. Agents use other clients.
 */
@ConfigurationProperties("app")
public record AppProperties(
        @DefaultValue("http://localhost:8080") String baseUrl,
        @DefaultValue("submissions@carrier.example") String mailbox,
        @DefaultValue Broker broker,
        @DefaultValue StepUp stepUp,
        @DefaultValue Limits limits,
        @DefaultValue Price price,
        @DefaultValue({"review-desk"}) List<String> trustedClients) {

    /** How long to wait for the broker before a reminder is drafted, and how many reminders. */
    public record Broker(@DefaultValue("3d") Duration reminderAfter, @DefaultValue("2") int maxReminders) {}

    /** The maximum age of the login when a person releases the underwriter file. */
    public record StepUp(@DefaultValue("15m") Duration maxAge) {}

    public record Limits(@DefaultValue("10485760") int maxMessageBytes, @DefaultValue("12") int maxAttachments,
                         @DefaultValue("60") int maxPages, @DefaultValue("10") int maxScannedPages, @DefaultValue("200000") int maxCharsPerDocument) {}

    /** US dollars per million tokens. Set these to your provider's price; 0 hides the cost. */
    public record Price(@DefaultValue("0") double inputPerMillion, @DefaultValue("0") double outputPerMillion) {}
}
