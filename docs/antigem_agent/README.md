# AntiGem Agent

Discussion record · 26 December 2026 · Working name

Build a lightweight Rust coding agent for AntiGem. The phone runs the agent loop and calls a model through the user's chosen API. A user should be able to open a project, choose a model, see exactly what AntiGem will send and decide which tools can run. An API chat should work without installing a coding CLI or setting up Linux.

This records the goals, tradeoffs and proposals from the discussion. The detailed architecture, platform matrix and implementation plan are still open. All sizes, timings and limits below are **unmeasured starting points**.

## Direction so far

- Prioritize fast startup, small downloads and low RAM use on 32-bit and 64-bit ARM phones.
- Give users control over the system prompt, context, provider settings, tool definitions, permissions and spending.
- Support ordinary tool calls and multi-step workflows. The model should be able to combine tools, branch on results and process data locally without writing JavaScript.
- Support both eager and lazy loading for Model Context Protocol (MCP) servers and tools.
- Keep a primary agent responsible for the task. Give specialists focused assignments and bring their reports back to the parent. Treat switching the whole conversation as an explicit choice, especially after a usage limit.
- Reuse AntiGem's existing agent integrations directly. The separate [Agent Client Protocol (ACP) proposal](../acp_docs/README.md) would extend delegation to additional agents.

## Phone footprint and portability

The motivation was the experience of installing agents that can take 150 MB or more, start slowly on a phone and offer limited customization. That figure is a user observation. Packaging, dependencies and ongoing memory use vary by agent.

| Proposed target for the API agent alone | Initial goal |
| --- | --- |
| Native binary per CPU architecture | 2–5 MB |
| Additional idle RAM | Under 10 MB |
| Additional active RAM | 15–30 MB |
| Local agent startup | Under 100 ms, measured separately from network and model latency |
| Constrained device of interest | A phone with 2 GB RAM |

The main targets are `armeabi-v7a` and `arm64-v8a`. Rust has [Android targets](https://doc.rust-lang.org/rustc/platform-support/android.html) for both and for the separate x86_64 build discussed. AntiGem's [current ARM packaging](../../app/build.gradle.kts) allows 32-bit installs, but the bundled Linux environment and local bridge are arm64. The 32-bit goal is direct API chat and compatible Android tools without that dependency. Terminal, chroot, external CLIs and individual MCP servers each need a usable runtime on the selected host.

One proposal is to load a Rust library through JNI on demand, reuse the Android app's networking, storage and UI, and avoid an extra idle service. Keep heavyweight tools optional. Account for external agents and servers separately when measuring actual resource use. See the [phone performance guide](../multiplatform_guide/ANDROID.md).

## What users should control

| Area | Ideas discussed |
| --- | --- |
| Agent profiles | Named presets with their own role, prompt, model, provider, tools, permissions and limits. Allow project and chat overrides. |
| System prompt | Replace it completely or leave it empty. Independently include or exclude global instructions, project files such as `AGENTS.md`, memory, skills, app and environment context, and server instructions. |
| Request inspection | Preview the assembled messages and tool definitions after expansion. Inspect requests, streamed responses, usage and errors with credentials redacted. Distinguish what AntiGem sends from any instructions the provider adds. |
| API settings | Base URL, API key, model ID, custom headers and body parameters, temperature, reasoning effort, output limit and context budget where supported. |
| Tools | Choose built-ins and MCP tools, customize descriptions, define custom tools, inspect resolved arguments and set Allow, Ask or Deny per tool. Show edits, commands, results and approvals in chat. |
| Context and cost | Choose compaction behavior, visible context sources, tool output limits, maximum calls per turn and token or spending budgets. Preview what would leave the current provider or host. |

An example profile could allow project reads and search, ask before edits and commands, disable browser and phone control, and expose only selected MCP tools. Enforce grants independently of the editable prompt. Keep API keys and secret headers in the platform credential store, separate from conversation history, logs and exports. Android already has [Keystore-backed settings](../../app/src/main/java/ai/antigem/data/security/BoundSecrets.kt).

## Tool calls and MCP

In ordinary [function calling](https://developers.openai.com/api/docs/guides/function-calling), the model requests a tool by name and supplies arguments. AntiGem collects the complete call, validates it, checks permissions, executes it and returns a result linked to the original call ID. Models can request several independent calls in one response. When the next action depends on a result, another model round trip is often needed.

The idea from [OpenCode's Code Mode](https://opencode.ai/docs/tools) is to let the model describe an entire workflow in one response. For example, list issues, filter high-priority ones, fetch their details concurrently, extract titles and create a note only if matches exist. Intermediate output stays local unless the workflow passes it to another service. The model can receive just the selected result or a short error report.

**One model response can drive many tool calls.** The individual [MCP tool requests](https://modelcontextprotocol.io/specification/latest/server/tools) still happen. A final model-written answer, a new decision or discovery of an unknown tool can require another model request.

### Discovery and loading

Separate when a server starts from when its tool schemas enter the model's context. Keep catalog metadata, current availability and user authorization distinct.

| Per-server mode | Proposed behavior |
| --- | --- |
| Eager | Connect and discover tools up front. Include enabled schemas immediately for tools used frequently. |
| Lazy | Search a local catalog of names, descriptions and schemas. Include likely matches before sending when possible. Connect or refresh on demand and validate current availability. |
| Disabled | Exclude the server from discovery and execution. |

Possible model-facing tools are `search_tools`, `describe_tools` and `execute_workflow`. Scope discovery to the current host, profile and grants. Refresh stale entries when the tool list changes. Prefer structured MCP results. Some existing handlers, including [Notes](../../app/src/main/java/ai/antigem/data/notes/NotesMcp.kt), return JSON inside text. Parse known formats, preserve ordinary text and handle tool errors explicitly.

AntiGem already has an [in-process MCP path for Mini Apps](../../app/src/main/java/ai/antigem/data/remote/AndroidLocalBridgeServer.kt) and an ordered [browser batch tool](../../app/src/main/java/ai/antigem/ui/browser/mcp/BrowserMcp.kt). These are useful examples. Agent calls need their own session identity and authorization, including when one workflow crosses servers.

### Rhai, CEL and execution modes

The leading candidate for programmable calls is [Rhai](https://rhai.rs/book/about/features.html), a scripting language embedded in Rust. The proposed **Native** mode exposes ordinary tools, **Code Mode** accepts a script and **Hybrid** offers both. Hybrid was suggested as a default. Native remains valuable for simple tasks and models that struggle with Rhai syntax.

This example shows what a model could send to `execute_workflow` to pin recent checklists with at least three unfinished tasks. AntiGem would supply `mcp()`, normalize successful results and surface failures. Each write still goes through the user's permission policy.

```rhai
let recent = mcp("notes_mcp.notes_list", #{ kind: "todo", limit: 5 });
let pinned = [];
for note in recent.notes {
    if !note.pinned && note.items_total - note.items_done >= 3 {
        mcp("notes_mcp.notes_update", #{ id: note.id, pinned: true });
        pinned.push(note.title);
    }
}
return pinned;
```

Rhai gives the model variables, loops, conditions, functions and error handling. Rust would provide operations such as bounded parallel calls, JSON parsing, regex, file search and large data transformations. Keep the script small. A short syntax reference and examples in the tool description may help models generate valid calls.

The earlier alternative was a structured JSON workflow with [CEL expressions](https://github.com/cel-rust/cel-rust). Rust would interpret steps such as `call`, `parallel`, `for_each`, `when`, `else`, `retry`, `parse_json`, `select` and `return`. CEL would handle filters, mappings and conditions. This makes the execution plan easier to inspect and bound, at the cost of maintaining a workflow format. Rhai was favored for more flexible chaining. Lua was another option. Compiling model-generated Rust on the phone would add a toolchain.

Embedding Rhai avoids launching Node.js for a workflow. A warm JavaScript engine can still outperform an interpreter on CPU-heavy loops. The expected gains come from avoiding extra processes, limiting model round trips and keeping large intermediate results out of prompts. Size, RAM, startup and script reliability still need comparison on phones.

### Limits and approvals

Rhai's [operation limit](https://rhai.rs/book/safety/max-operations.html) defaults to unlimited. The example limits discussed were 100,000 script operations, 30 tool calls, four concurrent calls, 60 seconds and 4 MB of intermediate data per workflow. Disable recursion, dynamic evaluation, module imports and direct file or network access in scripts. These figures and restrictions are proposals.

- Rust owns [asynchronous execution](https://rhai.rs/book/patterns/blocking.html), cancellation, timeouts, data bounds and actual tool calls. Counting interpreter operations alone cannot bound work done inside a native function.
- Validate the final arguments of every call, including calls in loops and batches. Show sensitive writes and transfers between services for approval. Treat tool output as data. A script or tool result cannot grant itself new permissions.
- Report partial success, failures and skipped steps. Retrying an entire workflow could repeat writes that already succeeded.

## Subagents and existing integrations

Keep the primary agent in charge of the conversation. For a focused task, give a specialist a short assignment, relevant context and chosen attachments. Return a report to the parent and let the user inspect the child's transcript, tools, progress, approvals, usage and result. For example, an inexpensive explorer could read the project while a reviewer checks a diff. The parent decides what to change.

| Kind of child | How it could run |
| --- | --- |
| Another Rust API profile | An asynchronous task in the same engine. Share connection pools, storage and permitted services. Give each child a separate prompt, model, context, history, budget and cancellation handle. |
| Existing AntiGem agent | Drive Codex, Claude Code, OpenCode, Antigravity or DeepSeek Harness through its existing integration. Each keeps its login, native session and runtime requirements. **ACP is optional for these agents.** |
| Additional ACP agent | Use a configured ACP profile on a host where the executable or adapter can run. Capabilities depend on the agent, protocol version and host permissions. |

The Teams [EngineRunner](../../app/src/main/java/ai/antigem/data/teams/engine/EngineRunner.kt) and [EngineSession implementations](../../app/src/main/java/ai/antigem/data/teams/engine/EngineSessions.kt) already drive native chats without a dedicated screen. They provide a starting point for sharing delegation with Teams and Jarvis. Keep the existing [offline Local agent](../multiplatform_guide/20.md) isolated from online requests and tool access.

Ideas for the shared controls include `spawn_agent`, `send_agent_message`, `get_status`, `wait_agent`, `wait_agents`, `get_result`, `cancel_agent` and `resume_agent`. These names illustrate the desired behavior. A user could address a specialist directly with an agent mention, or allow the primary model to delegate through a tool or Rhai. A future AntiGem MCP server could expose the same operations to compatible external agents so delegation works in either direction.

Start conservatively with two simultaneous children as a candidate default. Limit nesting, prevent delegation cycles, cap total cost across the task tree and allow cancellation from the parent. Keep child permissions within the parent's grants. Show which agent requested an approval. Coordinate overlapping file edits or use isolated worktrees. Each child can consume additional requests, tokens and quota. External agents also consume their own RAM. Release inactive sessions where reliable restoration is available.

## How ACP fits

The [universal ACP discussion](../acp_docs/README.md) covers user-added agents, registry discovery, custom launch profiles and capability negotiation. Keep three roles clear.

| Role | Purpose |
| --- | --- |
| AntiGem as ACP client | Let a user select a compatible external agent directly, even when the Rust API agent is unused. |
| Rust agent as ACP agent | Optionally expose the same core to other editors or hosts, for example through a future `antigem-agent --acp` entry point. A standalone CLI was also discussed. |
| Agent as MCP client | Discover and call tools on servers the user authorized for the session. |

The [Rust ACP SDK](https://agentclientprotocol.com/libraries/rust) supports both ACP roles. Putting the universal client in Rust is possible. The preference discussed was an independent client in the existing Go bridge beside the external process, with shared Kotlin controls. This fits a headless host and avoids requiring the Rust agent for every ACP chat. A separate process just for ACP would add deployment work. The final ownership decision is open.

Use [ACP v1](https://agentclientprotocol.com/protocol/v1/overview) as the proposed baseline and evaluate [v2 preview](https://agentclientprotocol.com/protocol/v2/migration) separately. Show only supported controls. For instance, [system prompt append or override](https://agentclientprotocol.com/protocol/v1/session-setup) depends on what the agent advertises. An override can still leave workspace context and tool policy in place. Pass only explicitly chosen MCP servers and credentials. An ACP approval dialog alone cannot restrict everything a launched executable can do.

## One chat with different agents

The main concern is continuity. A user can see the whole conversation while the next model sees only a fraction of it. Even a good summary can lose a constraint, a rejected approach or the reason for a decision. Switching the entire agent may also change the prompt, available tools, permissions and interpretation of the task.

| User intent | Preferred behavior discussed |
| --- | --- |
| Change models within one agent | Keep the session where the provider supports it. Recalculate the available context for the target model. |
| Ask a different agent to review or investigate | Delegate a limited task and bring the result back to the same primary agent. |
| Continue after a quota limit | Offer to wait or explicitly hand off to another agent. Preserve partial work and check outstanding operations first. |
| Change the primary agent | Switch at a safe turn boundary, label the change in the timeline and show what context will be shared. Keep automatic switching off by default. |

### The 500K-token Codex to Claude Code example

Suppose Codex reaches its usage limit after 500K tokens and the user chooses Claude Code. Cumulative usage can include repeated input. It does not tell us how much unique chat history exists or what still fits in the active context.

In [T3 Code](https://github.com/pingdotgg/t3code), the app keeps one visible thread and tracks separate provider sessions. Its [switch policy](https://github.com/pingdotgg/t3code/blob/main/apps/server/src/orchestration-v2/ProviderSessionTransitionPolicy.ts) can reuse a session, change models in place, restart and resume, create a session with a handoff or reject an unsupported switch.

On the first cross-agent handoff, Claude gets the new request and a selection of earlier messages labeled by source. T3's [handoff code](https://github.com/pingdotgg/t3code/blob/main/apps/server/src/orchestration-v2/ContextHandoffService.ts) can assemble this locally even after Codex runs out of quota. It does **not** need a fresh Codex-generated summary or send the entire 500K history.

- T3's [selection logic](https://github.com/pingdotgg/t3code/blob/main/packages/provider-core/src/server/handoffBudget.ts) starts with a default history allowance of roughly 16K tokens, subject to byte and context limits. It prioritizes the initial request, recent instructions and replies, and key outcomes such as file changes and commands.
- [Portable handoffs](https://github.com/pingdotgg/t3code/blob/main/docs/user/portable-handoffs.md) omit previous attachments, internal reasoning and raw tool state. References let the receiving agent retrieve omitted items. A constraint buried in the middle can still be missed.
- When a previous native session can resume, [T3 can select just the intervening turns](https://github.com/pingdotgg/t3code/blob/main/apps/server/src/orchestration-v2/Orchestrator.ts#L10838-L10940). [Delegated tasks](https://github.com/pingdotgg/t3code/blob/main/docs/user/subagents.md) are a separate way to involve another agent while keeping the primary session.

### Token cost and control in AntiGem

Four fresh handoffs carrying 16K tokens each would send roughly 64K history tokens before any new replies. Sending only missed messages reduces transfer size. Billing depends on the provider. For example, [OpenAI charges for earlier input in a response chain](https://developers.openai.com/api/docs/guides/conversation-state), and [prompt cache reuse](https://developers.openai.com/api/docs/guides/prompt-caching) can change with model selection or compaction. Track reported usage and label estimates or missing figures.

Before a switch, show the destination agent, profile, host, model, available context, estimated input and cost where known, and what will be omitted. Allow the user to cancel. Reserve room for the target's own context, system instructions, enabled tools, new request, attachments and response. For example, a fresh 65,536-token window with 5,000 tokens for instructions and tools and 8,192 for output leaves at most 52,344 tokens before the new message and attachments. Keep the new request intact and flag a request that cannot fit.

Possible sharing choices are **Full context** when eligible history fits, **Smart context** for selected history within a budget, **Summary only**, and **Fresh context** for the new request and explicitly selected material. Let the user inspect and restrict information before it crosses accounts, providers or hosts.

One idea is a rolling summary of the objective, user constraints, decisions and reasons, completed work, changed files, known problems and next steps. Keeping it current would help after an abrupt quota cutoff but consumes tokens. Preserve original messages separately. Scoped tools such as `search_history`, `read_message`, `get_decisions`, `get_changed_files` and `get_task_progress` could retrieve details on demand. Retrieved text also consumes context.

## API calls, persistence and recovery

### Streaming a turn

Support OpenAI-compatible Chat Completions, OpenAI Responses, Anthropic Messages, Gemini and custom endpoints through provider adapters. Normalize streamed text, provider-exposed reasoning, tool calls, usage, errors and completion for the existing chat UI. Preserve the provider-specific IDs, ordering and continuation data needed to resume. Keep partial tool arguments buffered until the complete call is available.

On Android, a proposed transport is a dedicated, reusable OkHttp client for provider traffic. AntiGem [already includes OkHttp and SSE](../../app/build.gradle.kts). Reuse connections, negotiate HTTP/2 where available and parse [streaming events](https://developers.openai.com/api/docs/guides/streaming-responses) incrementally. Keep provider credentials separate from bridge and hub authentication. Bound concurrent requests, handle cancellation, timeouts and rate limits, and back off on safe retries. A standalone Rust host may need its own transport.

### Three views of a conversation

| View | What it keeps |
| --- | --- |
| Saved history | The full user-visible record, including child transcripts, tool results, summaries and references to large data. |
| Chat screen | A small recent window, initially around 30–50 messages. Page older messages and load full tool output on demand. |
| Model request | Enabled instructions, selected project context and memory, a summary if enabled, recent turns, relevant tool results and the new request. Preserve tool calls with their results. |

SQLite with write-ahead logging (WAL) is the preferred candidate. It supports concurrent reads and a serialized writer with short transactions. AntiGem's [TeamsDb](../../app/src/main/java/ai/antigem/data/teams/store/TeamsDb.kt) uses Android SQLite. The [Local chat store](../../app/src/main/java/ai/antigem/data/agent/local/LocalChatStore.kt) rewrites a JSON file per conversation. JSONL favors appends but needs separate indexing for efficient queries. RocksDB adds a native dependency. See [Android's SQLite guidance](https://developer.android.com/topic/performance/sqlite-performance-best-practices).

The records discussed include threads, agent profiles and native sessions, messages and parts, turns and child runs, API request attempts, tool calls and approvals, handoffs, summaries, usage, attachments and project checkpoint references. Store large outputs and media in private files. Consider SQLite full-text search for history. Table layout and migrations remain open.

AntiGem currently fixes [AgentKind](../../chat-models/src/main/java/ai/antigem/domain/model/AgentKind.kt) when a conversation starts. A shared timeline could keep a stable AntiGem thread ID above the native conversations. Record the actual agent and model per turn. Bind each native session to the right project, profile, account and host, including its native ID and last confirmed turn. Preserve existing chats and avoid sending queued work to a new profile by accident.

### Interrupted turns

- Reuse the [chat backend](../../app/src/main/java/ai/antigem/data/agent/AgentChatBackend.kt), [session store](../../app/src/main/java/ai/antigem/data/agent/ChatSessionStore.kt) and [durable queue](../multiplatform_guide/08.md) patterns. Give each active turn one owner across screen changes.
- Candidate buffering intervals were 32–50 ms for visible text updates and about 500 ms for partial text saves. An abrupt process death can lose the latest unsaved text. Save user submissions, approvals, tool starts and results, child lifecycle changes and terminal events immediately.
- Distinguish queued, requesting, streaming, waiting for approval, executing tools, completed, cancelled, interrupted, failed and unconfirmed states. On restart, show committed progress and restore pending work only when its owner and session can be confirmed. A readable transcript alone does not guarantee native continuation.
- Reconcile uncertain requests against provider history or actual workspace state before retrying. If the app died after a file write but before recording success, inspect the file first. Keep ambiguous work under review to prevent duplicate charges or repeated side effects.

## Questions for the architecture discussion

One idea was to separate the Rust API agent core from reusable coordination for scheduling, subagents and handoffs. Both could ship in one library. Manual agent selection would need no extra model call. Other candidates discussed were Tokio with selected features, Serde for JSON and Kotlin adapters for Android services.

Before implementation, use the [multiplatform roadmap](../multiplatform_guide/README.md), [Device Link architecture](../device_link_guide/ARCHITECTURE.md) and [shared tool plans](../multiplatform_guide/25.md) to settle the remaining choices with the user.

- Which features run directly on Android, in Termux or chroot, on standalone desktop, on a linked PC or on a headless server? Which operations remain available on 32-bit phones?
- Which responsibilities belong to Rust, shared Kotlin and the existing Go bridge? How can Teams, Jarvis and other agents share delegation without depending on an active Rust model session?
- Which tool modes, providers, MCP transports, permission defaults and resource limits should ship first? How reliably do target models write Rhai compared with structured workflows?
- How much context may cross a provider boundary, when is maintaining a summary worth its cost, and should full agent switching be included initially?
- What size, startup, RAM, streaming, recovery and token-cost measurements would justify the choices on real devices?
