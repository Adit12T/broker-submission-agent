# Demo in 4 minutes

Before you start: run the stack, run `python3 evals/generate.py`, and log in as `underwriter`.

| Time | Do | Say |
|---|---|---|
| 0:00 | Show `evals/data/dev/013.eml` | "A broker sent an email and two PDF files. The number of vehicles is different in two places, and one PDF tries to instruct the AI." |
| 0:30 | Add the file in the desk. Click a value | "Each value has its proof. If the model cannot quote it, the value is not used." |
| 1:15 | Show the warnings and the open items | "Code decides what is missing. The attack is only a warning, because no agent can send anything." |
| 1:45 | Edit the email, then send it | "My approval is for exactly this text. If one letter changes, the approval is not valid." |
| 2:15 | Kill the service and start it again | "Temporal continues at the same step. The email is not sent twice." |
| 3:00 | Ask an MCP client: "What is missing in SUB-1001?" | "An outside agent has its own token. It can read and suggest. There is no approve tool." |
| 3:30 | Show the results table in the README | "The rules are perfect on a format that they know and poor on a new one. That is the reason for the model, and it is measured." |
