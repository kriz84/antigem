# Universal ACP support in AntiGem

Discussion draft · 25 December 2026

Users should be able to add a coding agent to AntiGem themselves, select it in the usual agent picker and work in the current project. When a new agent uses features AntiGem already understands, users should be able to use it without waiting for an app release.

## What 100% compatibility would mean

The proposed target is **every required and optional client feature in a named stable version of the Agent Client Protocol (ACP)**. That includes requests AntiGem sends, requests it answers, notifications, errors and the controls users need to operate each feature. This is a goal. We have not implemented or verified it.

There are three separate questions for any feature.

1. Does the negotiated ACP version define it?
2. Does this agent or its adapter expose it for this session?
3. Can AntiGem provide it on the selected host with the permissions granted?

For example, AntiGem can keep a readable transcript even if an agent cannot reload a session. In that case, opening the transcript should not imply that the agent can continue with its original context. A compatibility view should explain whether the limitation comes from the agent, AntiGem, the host or a permission decision.

ACP connects AntiGem to the agent. The Model Context Protocol (MCP) connects agents to tools and services. AntiGem could pass selected MCP servers to an ACP session where supported. Adding an agent should never implicitly share every configured server or credential with it.

## How adding an agent could work

1. Choose an entry from the [ACP Registry](https://github.com/agentclientprotocol/registry) or create a custom profile for an installed agent or adapter.
2. Choose where the agent runs. Review the executable, arguments, working directory, environment and any required sign-in before launching it. A connection check runs code on that host.
3. Connect, negotiate the protocol version and show the capabilities the agent reports. Explain missing dependencies or unsupported features.
4. Save the profile and select it in the agent picker. Multiple profiles could use the same executable with different accounts or launch settings.

Keep existing built-in integrations for their deeper workflows. A generic ACP profile should have a persistent identity so renaming it or changing the default agent cannot silently route existing conversations to another profile.

## What the shared client should cover

This is a summary for discussion. The versioned schema and protocol rules would determine the complete checklist.

| Area | Expected behavior |
| --- | --- |
| Connection and authentication | Negotiate versions and capabilities, handle supported sign-in and sign-out flows, explain failures and recover from disconnection. |
| Sessions | Create, list, load or resume, replay history, rename, close and delete sessions where supported. Preserve the link between the AntiGem conversation, host, profile and agent session. |
| Chat | Send supported text, images, audio and resource references. Stream responses and any reasoning the agent shares. Handle cancellation, completion, errors and usage updates. |
| Agent activity | Show plans, tool progress, results, diffs, terminal output and subagent activity when reported. |
| User interaction | Present permission choices and structured questions, return the user's decision and handle cancelled or expired requests. |
| Host services | Support the file and terminal operations defined by the negotiated version, subject to workspace access and host permissions. |
| Session controls | Render advertised models, modes, reasoning levels, other configuration options and slash commands. Refresh them as the session changes. |
| MCP | Pass approved server configurations using the transports supported by the agent and accessible from its host. |

## Avoiding one-off integrations

**Build controls from what the agent advertises.** For example, an agent might add a “Thinking style” selector with Creative, Balanced and Precise options. If it uses a supported ACP selector type, AntiGem can show its label, current value and choices, send the selected ID back and apply the updated options. No agent-specific code is needed. The same principle applies when an agent adds a slash command.

| Where a feature is exposed | How AntiGem should handle it |
| --- | --- |
| Standard ACP method or event | Implement it once for all compatible agents. Treat missing client support as an AntiGem gap. |
| New option or command using a known format | Discover it from the session and update the UI automatically. |
| Launch flag, environment variable or config file | Let the user configure it in a profile. For example, [Copilot CLI](https://docs.github.com/en/copilot/reference/copilot-cli-reference/acp-server) documents launch settings for tool filtering and reasoning effort. |
| Custom method or metadata | Handle unknown extensions according to ACP. A future extension mechanism could add explicit mappings and permission checks. A method name alone cannot tell us how to use it safely. |
| Feature available only in the vendor's app | Explain the limitation. The vendor or an adapter would need to expose it before a generic client could use it. |

See [session configuration](https://agentclientprotocol.com/protocol/v1/session-config-options), [slash commands](https://agentclientprotocol.com/protocol/v1/slash-commands) and [extensions](https://agentclientprotocol.com/protocol/v1/extensibility).

## Agent coverage

The [registry snapshot](https://cdn.agentclientprotocol.com/registry/v1/latest/registry.json) reviewed on 25 December 2026 contained 46 entries, including a legacy OpenCode ID and a legacy Kimi CLI entry. The count changes over time. The [manual agent directory](https://agentclientprotocol.com/get-started/agents) also lists agents outside the registry.

Examples worth evaluating include Cursor, GitHub Copilot CLI, Gemini CLI, Kiro, Kilo Code, Qwen Code, Kimi Code, Grok Build, Mistral Vibe and Factory Droid. Pi, Codex and Claude Agent SDK illustrate the adapter route. An adapter can expose a different feature set from the original CLI. These are candidates for evaluation, not tested AntiGem integrations.

## Decisions for the next discussion

- **Versions.** [ACP v1](https://agentclientprotocol.com/protocol/v1/overview) is the stable baseline at the time of writing. [v2 is in preview](https://agentclientprotocol.com/protocol/v2/migration) and changes authentication, session handling and prompt completion. Decide when to support it and how to preserve v1 behavior.
- **Platforms and execution.** Which combinations of Android, Termux, Linux chroot, standalone desktop, linked PC and headless server should work? A Linux binary may not run directly in Termux. The host needs access to the project, runtime and credentials.
- **Architecture.** One option is to run the [stdio ACP client](https://agentclientprotocol.com/protocol/v1/transports) in the existing Go bridge beside the agent and share session state and UI in Kotlin. Compare this with a Kotlin client and consider how each would serve a headless host. Follow the [multiplatform roadmap](../multiplatform_guide/README.md) and [Device Link architecture](../device_link_guide/ARCHITECTURE.md).
- **Distribution and trust.** Decide whether the registry provides discovery only or also installation and updates. Define how users review commands, protect secrets and grant host access. ACP permission prompts alone cannot sandbox a launched process.
- **Extensions.** Decide whether proprietary features belong in profile settings, community extensions or dedicated integrations.
- **Evidence.** Before claiming full coverage, pin a specification revision and map every client obligation to conformance tests, including optional capabilities, absent capabilities, failures and cancellation. Track real agent, adapter and host compatibility separately from protocol coverage.
