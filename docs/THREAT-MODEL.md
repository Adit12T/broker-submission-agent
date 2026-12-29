# Threat model

The input of this system is email from strangers. The main risk is that a document makes the agent do something.

## The rule

An agent with bad intentions, or an agent that a document has tricked, must not be able to send an email, release a file or change a decision.
The design does not trust the model for this. It removes the ability.

| Threat | Control | Where it is tested |
|---|---|---|
| A document holds instructions for the agent | The model reads documents as marked data. No agent has a tool that sends, approves or releases | `flow.py`, held-out set with attacks |
| Instructions in white, tiny or hidden text | The reader removes text that a person cannot see, and warns the person | `IntakeTest` |
| The model makes up a value | Each value needs a quote. Code checks that the quote is in the document and shows the value | `RulesTest` |
| The model promises a price or coverage | Code refuses such sentences and uses the standard text. The model never writes the list of questions | `OutputChecksTest` |
| The text changes after a person approved it | An approval is for one SHA-256 hash. The database refuses to change a draft | `StoreTest`, `flow.py` |
| Code sends without approval | A PostgreSQL trigger refuses an outbox row or a released file without an approved draft | `StoreTest` |
| The same email is sent twice after a crash | One outbox row for each draft, and a fixed Message-ID, so that a rare second copy can be found | `flow.py --crash` |
| A broker's file attacks the browser of the person | The desk shows text only. The original file is always a download, never a page | `flow.py` |
| A wrong character in a scan becomes a fact | The desk marks each scan and gives the original file. The evidence check cannot find this | `IntakeTest`, `flow.py` |
| An agent uses a person's rights | Agents and people have different clients, audiences and scopes. Decisions refuse agent and service accounts | `PersonTest`, `flow.py` |
| An open browser is used later to release a file | A release needs a login from the last 15 minutes (RFC 9470, step-up authentication) | `PersonTest` |
| The next person on the same computer uses the login | A logout also ends the Keycloak session | `flow.py` |
| A huge email fills the memory | The service stops reading at the size limit | `flow.py` |
| A stranger answers in the name of the broker | A reply counts only if the reference and the sender address match | `flow.py` |
| Data goes to a new address | The recipient is the sender of the first email. Agents and documents cannot change it | `flow.py` |
| Someone changes the history | The audit log is append-only and each row holds the hash of the row before it | `StoreTest` |
| Script in a document attacks the desk | The desk uses `textContent` only, with a strict Content Security Policy | code review |
| An agent works without end | At most 12 tool calls in one task, then an error | `InvestigatorTest` |

## What is not covered

- The service trusts the `From` address that the mail gateway gives. A real gateway must check SPF, DKIM and DMARC (the standards that prove who sent an email).
- A document can lie. The agent then reports the lie with its source. A person must judge it.
- The list of attack phrases is not complete. It is a warning for the person and not the protection.
- A person with write access to the database can delete the newest audit rows. Send the hashes to another system to detect this.
- Temporal and PostgreSQL have no transport encryption or fine access rules in the local stack.
- PDFBox and Tesseract open files from strangers. They run in a container without root rights and with a read-only disk, but not in a sandbox of their own.
- There is no virus scan and no data retention job.
