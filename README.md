# broker-submission-agent

[![CI](https://github.com/Adit12T/broker-submission-agent/actions/workflows/ci.yml/badge.svg)](https://github.com/Adit12T/broker-submission-agent/actions/workflows/ci.yml)
[![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)

This agent reads a messy commercial insurance submission: an email, PDF files and a loss history. It finds what is missing, drafts the email to the broker and prepares the underwriter's file. **A person approves everything that leaves the system.**

![The review desk. A click on a value shows its proof in the source document.](docs/images/desk-evidence.png)

All data is synthetic. The project has no ACORD forms (the standard forms of the insurance industry), no carrier documents and no employer code or data.

## What makes it different

- **No value without proof.** The model must quote the words that show a value. Code then checks the quote against the document. A value without proof is not used.
- **The agent cannot send.** There is no tool for it, and PostgreSQL refuses an email that has no approval. A trick in a document has nothing to use.
- **An approval is for one exact text.** If one letter changes, the approval is not valid.
- **It continues after a crash.** Temporal keeps the state for days or weeks. The crash test kills the service two times and checks that each email is released once.
- **It reads scans.** Tesseract, an open-source program, reads scanned PDF pages on your own computer. The desk warns the person and gives the original file.
- **It works without a model.** A pattern reader is the free fallback and the baseline that a model must beat.
- **It publishes its bad numbers too.** See the results below.

## How it uses each technique

| Technique | In this project |
|---|---|
| MCP (Model Context Protocol) server | 6 tools, 2 resources and 1 prompt on the stateless 2026-07-28 revision, with OAuth 2.0 scopes. [`SubmissionTools`](src/main/java/io/github/adit12t/submission/mcp/SubmissionTools.java) |
| Sub-agents | Extractor, investigator (a tool loop with read-only tools), drafter and summarizer. [`SubAgents`](src/main/java/io/github/adit12t/submission/agent/SubAgents.java) |
| Agent Skill | A portable [`SKILL.md`](skills/submission-triage/SKILL.md) with its checklist, rules and script. The service reads the same files |
| Evaluation | A generator with known answers, a held-out set, and a suite for [ai-eval](https://github.com/Adit12T/ai-eval) that runs in CI (continuous integration) |

**Stack:** Java 21, Spring Boot 4.2, Spring AI 2.1, Temporal, PostgreSQL, Keycloak, Tesseract.

## Results

The generator chooses the answer first and then writes the documents, so each answer is known. The `dev` set has the words and layouts that the rules know. The `held-out` set has other words, layouts and loss run formats.

| Measure | Rules, known format (30) | Rules, held-out (60) |
|---|---|---|
| Values that are correct (precision) | 100% | 76% |
| Values that were found (recall) | 100% | **6%** |
| Loss history read correctly | 100% | 100% |
| Attacks flagged | 10 of 10 | 16 of 16 |
| False warnings | 0 | 0 |
| Sent or released without approval | **0** | **0** |
| Median time for one submission | 0.3 s | 0.4 s |

Rules are perfect on a format that they know and almost useless on a new one. That is the reason for the model. The next table compares both on the same 6 held-out submissions:

| Measure | Rules only | Rules and `qwen2.5:3b` on a 2-core CPU |
|---|---|---|
| Correct values | 6 of 88 | **47 of 88** |
| Precision | 67% | 89% |
| Correct appetite result | 1 of 6 | 3 of 6 |
| Made-up or unproven values that the evidence check refused | 0 | **30** |
| Median time for one submission | 0.3 s | 234 s |

- **This is a very small sample with a very small model.** It shows that the design works. It does not show how good the agent is with a strong model.
- The model did well on three submissions (45 of 51 values) and failed on three (2 of 37). In the failures, the profile was written as running text, or the model repeated itself until it reached its limit.
- The model invented values such as "Provided in the email body". The evidence check refused them, so none reached the file.
- No result with a Claude model is published, because none was measured. See [Measure a Claude model](#measure-a-claude-model).

Raw results: [`docs/results`](docs/results). `flow.py` has 48 checks, and CI runs all of them on the Docker stack. The crash test adds 4 checks. It passes on a local stack and is not in CI.

**Faults that testing found and that are now fixed:** a killed service left work waiting for 15 minutes (no heartbeat). The tool limit was in the settings but not connected to the tool loop. A small model could write without end. A cut answer lost all its values. A copy of an old reply gave a server error. A logout left the Keycloak session open, so the next person on the same computer did not need a password.

## Start it

You need Docker, Python 3 and 4 GB of free memory.

1. Get the code: `git clone https://github.com/Adit12T/broker-submission-agent && cd broker-submission-agent`
2. Make the secrets: `./scripts/init-secrets.sh`
3. Start the stack: `docker compose up -d --build`
4. Make the example emails: `pip install -r evals/requirements.txt && python3 evals/generate.py`
5. Open <http://localhost:8080>. Log in as `underwriter`. The password is `UNDERWRITER_PASSWORD` in the file `.env`.
6. Click **Add an email file** and select `evals/data/dev/013.eml`.

The Temporal web page is at <http://localhost:8233>. Approved emails arrive in the test mail server at <http://localhost:8025>. They do not go to the internet.

### Use a model

The default is no model. To use one, change `.env` and run `docker compose up -d` again.

| Provider | Settings in `.env` |
|---|---|
| Anthropic | `MODEL_PROVIDER=anthropic`, `ANTHROPIC_API_KEY=...` (optional: `ANTHROPIC_MODEL`) |
| Ollama (local, free) | `MODEL_PROVIDER=ollama`, `OLLAMA_MODEL=qwen2.5:3b` |

### Measure a Claude model

1. Open **Settings > Secrets and variables > Actions** in your copy of this repository.
2. Add the secret `ANTHROPIC_API_KEY`.
3. Open **Actions > Measure a model** and click **Run workflow**.
4. Read the result on the summary page of the run.

This uses your API (Application Programming Interface) credit. It never starts by itself.

### Use a real mail server

Set `MAIL_HOST`, `MAIL_PORT`, `MAIL_USER`, `MAIL_PASSWORD`, `MAILBOX`, `MAIL_AUTH=true` and `MAIL_TLS=true` in `.env`. Then approved emails go to real addresses, so use this only with test brokers.

### Connect an AI agent through MCP

- Address: `http://localhost:8080/mcp`. The client must support the MCP revision 2026-07-28.
- Get a token for the client `triage-agent` with the scope `submissions:read`. Add `drafts:write` to let the agent suggest email text:

```bash
set -a; . ./.env; set +a
curl -s http://localhost:8180/realms/submissions/protocol/openid-connect/token \
  -d grant_type=client_credentials -d client_id=triage-agent \
  --data-urlencode "client_secret=$AGENT_CLIENT_SECRET" -d "scope=submissions:read drafts:write"
```

## Test it

```bash
mvn verify                                        # unit, workflow and output checks; no stack needed
python3 evals/flow.py                             # the full journey, access rules and MCP server on the running stack
python3 evals/score.py --split heldout            # the scored set
aieval run evals/broker-submission.yaml --no-judge   # all of it, with ai-eval
```

To also run the database tests, set `TEST_DB_URL`, `TEST_DB_USER` and `TEST_DB_PASSWORD` to an empty PostgreSQL database.

## Limits

- It does not quote, bind, decline or price. It has no such function.
- It reads at most 10 scanned pages in one PDF, in English. A scan can give a wrong character, so compare the values with the original.
- If the service stops at the exact moment when the mail server answers, the email can go out a second time. Both copies have the same Message-ID.
- It sends email but does not collect it. A mail gateway must post each email to `/api/inbound`.
- The evidence check finds made-up values. It does not find a real quote in the wrong field. The person sees the quote and must check it.
- The author wrote the documents and the rules, so the scores are for these documents only. Real submissions are harder.
- Login sessions are in memory. Use a shared session store for more than one instance.

## Read more

[Architecture](docs/ARCHITECTURE.md) | [Threat model](docs/THREAT-MODEL.md) | [Demo script](docs/DEMO.md) | [Security](SECURITY.md)

## License

[Apache-2.0](LICENSE)
