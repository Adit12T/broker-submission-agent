# ADR 3: Approval is not an MCP tool

**Status:** accepted

**Context.** MCP (Model Context Protocol) clients can ask a person to confirm a tool call. The server cannot know if the client really asked.

**Decision.** The MCP server has no tool to approve, send or release. An agent can only suggest a text. A person decides in the review desk, with a login of their own.

**Result.** A stolen agent token can read submissions and suggest texts. It cannot send anything.
