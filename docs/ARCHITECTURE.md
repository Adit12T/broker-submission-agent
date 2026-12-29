# Architecture

```mermaid
flowchart LR
  M[Mail gateway] -->|email| API[REST API]
  API --> W{{Temporal workflow<br/>supervisor}}
  W --> R[Reader<br/>email, PDF, scan, CSV]
  W --> X[Extractor<br/>sub-agent]
  W --> G[Evidence check<br/>and rules]
  W --> I[Investigator<br/>sub-agent with read-only tools]
  W --> D[Drafter<br/>sub-agent]
  W --> S[Summarizer<br/>sub-agent]
  D --> P[(Draft + SHA-256)]
  S --> P
  P --> H([Person in the review desk])
  H -->|approve this hash| W
  W -->|only after approval| O[(Outbox / released file)]
  O -->|SMTP| B[Mail server]
  A[Outside AI agent] -->|MCP, own token| T[MCP server<br/>read and suggest]
  T --> P
```

## Who decides what

| Task | Done by | Reason |
|---|---|---|
| Find values in messy text | Model, with a pattern reader as the fallback | Words differ from broker to broker |
| Accept or refuse a value | Code | A model cannot check itself |
| Decide what is missing, conflicts, loss history, appetite | Code, from the rules in the Agent Skill | The same input must always give the same result |
| Search again for a missing field | Model with read-only tools | Avoids questions that the documents already answer |
| Write the opening and closing of an email | Model, then a code check | Tone is a language task |
| Write the list of questions | Code | No question can be lost |
| Send, release, close | Person | It has consequences outside the system |

## Main decisions

- [ADR 1: Temporal is the supervisor, not a model](adr/0001-temporal-supervisor.md)
- [ADR 2: No value without a quote](adr/0002-evidence.md)
- [ADR 3: Approval is not an MCP tool](adr/0003-no-approval-tool.md)
- [ADR 4: Spring AI 2.1 for the 2026-07-28 MCP revision](adr/0004-spring-ai-2-1.md)

(ADR: Architecture Decision Record.)

## Life of a submission

`READING` → `AWAITING_EMAIL_APPROVAL` → `WAITING_FOR_BROKER` → `READING` → `AWAITING_FILE_APPROVAL` → `REFERRED` or `CLOSED`

- A new reply from the broker withdraws a draft that waits, because the draft is out of date.
- After 3 days without an answer, the agent drafts a reminder. The reminder also needs approval. After 2 reminders, the underwriter gets the file with its open items.
- The Temporal history holds only ids, hashes, the name of the person and the text of an edit or a reason. Broker documents stay in PostgreSQL.
