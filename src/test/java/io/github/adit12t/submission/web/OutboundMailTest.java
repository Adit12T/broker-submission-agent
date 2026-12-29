package io.github.adit12t.submission.web;

import io.github.adit12t.submission.AppProperties;
import io.github.adit12t.submission.store.SubmissionStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

class OutboundMailTest {
    private final UUID draft = UUID.randomUUID();
    private final SubmissionStore store = mock(SubmissionStore.class);

    /** A mail server for one email. It answers {@code toRecipient} to the RCPT command. */
    private static CompletableFuture<String> server(ServerSocket socket, String toRecipient) {
        return CompletableFuture.supplyAsync(() -> {
            StringBuilder data = new StringBuilder();
            try (var c = socket.accept(); var in = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
                var out = c.getOutputStream();
                out.write("220 test\r\n".getBytes());
                boolean body = false;
                for (String l; (l = in.readLine()) != null; ) {
                    if (body) {
                        if (l.equals(".")) { body = false; out.write("250 ok\r\n".getBytes()); } else data.append(l).append('\n');
                    } else if (l.startsWith("RCPT")) out.write((toRecipient + "\r\n").getBytes());
                    else if (l.equals("DATA")) { body = true; out.write("354 go\r\n".getBytes()); }
                    else if (l.equals("QUIT")) { out.write("221 bye\r\n".getBytes()); break; }
                    else out.write("250 ok\r\n".getBytes());
                }
            } catch (IOException e) { /* the client closed the connection */ }
            return data.toString();
        });
    }

    private OutboundMail mail(String host, int port) {
        when(store.undelivered(draft)).thenReturn(Optional.of(new SubmissionStore.Sent("dana@broker.example", "Need [SUB-1]", "Hello Dana", Instant.now(), null, null)));
        var sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        var beans = new StaticListableBeanFactory();
        beans.addBean("sender", sender);
        return new OutboundMail(beans.getBeanProvider(JavaMailSender.class), host, store, new Binder(new MapConfigurationPropertySource(Map.of())).bindOrCreate("app", AppProperties.class));
    }

    @Test
    void sendsTheApprovedTextWithAFixedMessageId() throws Exception {
        try (var socket = new ServerSocket(0)) {
            var got = server(socket, "250 ok");
            mail("localhost", socket.getLocalPort()).deliver(draft);
            assertThat(got.join()).contains("Hello Dana").contains("To: dana@broker.example").contains("Message-ID: <" + draft + "@carrier.example>");
            verify(store).delivered(draft, null);
        }
    }

    @Test
    void aFinalRefusalIsShownAndNotTriedAgain() throws Exception {
        try (var socket = new ServerSocket(0)) {
            server(socket, "550 no such user");
            mail("localhost", socket.getLocalPort()).deliver(draft);
            verify(store).delivered(any(), contains("refused"));
        }
    }

    @Test
    void aServerThatIsDownIsTriedAgain() throws Exception {
        int free;
        try (var s = new ServerSocket(0)) { free = s.getLocalPort(); }
        assertThatThrownBy(() -> mail("localhost", free).deliver(draft)).hasMessageContaining("not available");
        verify(store).delivered(any(), contains("tries again"));
    }

    @Test
    void withoutAMailServerNothingLeaves() {
        mail("", 25).deliver(draft);
        verify(store, never()).delivered(any(), any());
    }
}
