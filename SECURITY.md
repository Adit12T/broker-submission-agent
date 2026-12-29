# Security

## Report a problem

Use **Security > Report a vulnerability** in this GitHub repository. Do not open a public issue.
Do not put real broker or client data in a report.

## Scope

This is a demo project with synthetic data. It is not in production anywhere.
The threat model is in [docs/THREAT-MODEL.md](docs/THREAT-MODEL.md).

## Secrets

- There are no secrets in this repository. `scripts/init-secrets.sh` makes random secrets in `.env`, and Git ignores that file.
- Do not use the demo realm in `deploy/realm.json` for a public service.
