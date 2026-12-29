package io.github.adit12t.submission.web;

import io.github.adit12t.submission.AppProperties;
import io.github.adit12t.submission.domain.Model.*;
import io.github.adit12t.submission.security.Person;
import io.github.adit12t.submission.store.AuditLog;
import io.github.adit12t.submission.store.SubmissionStore;
import io.github.adit12t.submission.store.SubmissionStore.Row;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class ApiController {
    private final SubmissionService service;
    private final SubmissionStore store;
    private final AuditLog audit;
    private final Person person;
    private final AppProperties props;

    public ApiController(SubmissionService service, SubmissionStore store, AuditLog audit, Person person, AppProperties props) {
        this.service = service;
        this.store = store;
        this.audit = audit;
        this.person = person;
        this.props = props;
    }

    public record Received(String reference, int round, boolean created) {}
    public record DecisionRequest(UUID draftId, String sha256, String action, String reason) {}
    public record EditRequest(UUID draftId, String sha256, String subject, String body) {}
    public record Usage(int modelCalls, int inputTokens, int outputTokens, long modelMs, double costUsd) {}
    public record Detail(Row submission, Analysis analysis, List<Doc> documents, Draft pending, List<Draft> drafts, List<SubmissionStore.Sent> sent,
                         SubmissionStore.Referral referral, List<SubmissionStore.Step> steps, Usage usage, List<AuditLog.Event> audit) {}

    @GetMapping("/me")
    public Map<String, Object> me(Authentication a) {
        return Map.of("name", person.name(a), "canReleaseFile", Person.has(a, "UNDERWRITER"),
                "canApproveEmail", Person.has(a, "ASSISTANT") || Person.has(a, "UNDERWRITER"), "canUpload", Person.has(a, "INTAKE"));
    }

    @PostMapping(value = "/inbound", consumes = {"message/rfc822", MediaType.APPLICATION_OCTET_STREAM_VALUE})
    public ResponseEntity<Received> inbound(HttpServletRequest request) throws IOException {
        // Reads one byte more than the limit, so that a huge message never fills the memory. The parser then refuses it.
        var in = service.receive(request.getInputStream().readNBytes(props.limits().maxMessageBytes() + 1));
        return ResponseEntity.status(in.created() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(new Received(in.reference(), in.round(), in.created()));
    }

    @GetMapping("/submissions")
    public List<Row> list(@RequestParam(required = false) Status status, @RequestParam(defaultValue = "100") int limit) {
        return store.list(status == null ? null : status.name(), Math.clamp(limit, 1, 500));
    }

    @GetMapping("/submissions/{reference}")
    public Detail detail(@PathVariable String reference) {
        Row s = service.get(reference);
        var steps = store.steps(s.id());
        int in = steps.stream().mapToInt(SubmissionStore.Step::inputTokens).sum(), out = steps.stream().mapToInt(SubmissionStore.Step::outputTokens).sum();
        double cost = (in * props.price().inputPerMillion() + out * props.price().outputPerMillion()) / 1_000_000;
        return new Detail(s, store.analysis(s.id()).orElse(null), store.documents(s.id()), store.pendingDraft(s.id()).orElse(null), store.drafts(s.id()), store.sent(s.id()),
                store.referral(s.id()).orElse(null), steps, new Usage(steps.size(), in, out, steps.stream().mapToLong(SubmissionStore.Step::durationMs).sum(), cost), audit.of(s.id()));
    }

    /** Always a download, so the browser never opens a broker's file inside the desk. */
    @GetMapping("/submissions/{reference}/documents/{id}/original")
    public ResponseEntity<byte[]> original(@PathVariable String reference, @PathVariable UUID id) {
        var file = service.original(service.get(reference), id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.name()).build().toString()).body(file.content());
    }

    @PutMapping("/submissions/{reference}/draft")
    public Draft edit(@PathVariable String reference, @RequestBody EditRequest r, Authentication a) {
        return service.edit(service.get(reference), r.draftId(), r.sha256(), r.subject(), r.body(), person.requirePerson(a));
    }

    @PostMapping("/submissions/{reference}/decision")
    public ResponseEntity<Void> decide(@PathVariable String reference, @RequestBody DecisionRequest r, Authentication a) {
        String who = person.requirePerson(a);
        if (r.draftId() == null || r.sha256() == null || !("APPROVE".equals(r.action()) || "REJECT".equals(r.action()))) throw new IllegalArgumentException("draftId, sha256 and action (APPROVE or REJECT) are required");
        boolean approve = "APPROVE".equals(r.action());
        if (!approve && (r.reason() == null || r.reason().isBlank())) throw new IllegalArgumentException("a rejection needs a reason");
        if (r.reason() != null && r.reason().length() > 1000) throw new IllegalArgumentException("the reason is too long");
        Row s = service.get(reference);
        Draft d = store.drafts(s.id()).stream().filter(x -> x.id().equals(r.draftId())).findFirst()
                .orElseThrow(() -> new SubmissionService.ConflictException("This draft does not belong to " + reference));
        if (d.kind() == DraftKind.UNDERWRITER_FILE) {
            if (!Person.has(a, "UNDERWRITER")) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an underwriter can decide on the file.");
            person.requireFreshLogin(a);
        }
        service.decide(s, r.draftId(), r.sha256(), approve, who, r.reason());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/audit/verify")
    public AuditLog.Verification verify() { return audit.verify(); }
}
