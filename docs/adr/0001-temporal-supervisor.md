# ADR 1: Temporal is the supervisor, not a model

**Status:** accepted

**Context.** A submission can wait for days for a broker or a person. The service can stop at any time. A model that plans the steps can also skip a step.

**Decision.** A Temporal workflow decides the order of the steps. Each sub-agent is one step with one task.

**Result.** A restart continues at the same step. The order is code, so tests can prove that nothing leaves without approval.
The first crash test found a real fault: a killed service left a step that Temporal only started again after 15 minutes. The long steps now send a heartbeat, and the work continues after about 20 seconds.
