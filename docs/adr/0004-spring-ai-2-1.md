# ADR 4: Spring AI 2.1 for the 2026-07-28 MCP revision

**Status:** accepted

**Context.** The plan was Spring AI 2.0. The MCP revision of 2026-07-28 removes sessions, so any server instance can answer any request. Spring AI supports this revision from version 2.1, on Spring Boot 4.2 ([release notes](https://spring.io/blog/2026/11/20/spring-ai-2-1-0-GA-available-now/)).

**Decision.** Use Spring AI 2.1 with `spring.ai.mcp.server.protocol: MODERN`.

**Result.** Clients that only know older MCP revisions cannot connect. To support them, set the protocol to `STREAMABLE`.
The MCP endpoint refuses each request with an `Origin` header, so web pages cannot call it.
