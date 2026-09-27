# Harness adapters

`AgentBackend` is the app-facing boundary for sessions, transcripts, streaming turns, run control, models, and the existing catalog and job screens. `Backends.create(SettingsStore)` selects it from **Server type**; Hermes and a text-only Claude Code bridge are available. `HermesApi` remains the wire implementation, and its `Message`, `SessionInfo`, `StreamListener`, `RunOutcome`, and related types remain shared models. A bridge should translate its native events into those models. The UI reads `capabilitiesForUi()` before offering backend-specific actions; each adapter must also reject unsupported calls if reached through a deep link.

| Capability | Hermes | Claude Agent SDK bridge | Codex app-server bridge | OpenClaw / Open WebUI |
| --- | --- | --- | --- | --- |
| jobs, skills, toolsets | yes | bridge-defined jobs; SDK skills/tools need translation | no native jobs; skills/tools need translation | adapter-specific; unset until mapped |
| approvals, steer | yes | permission callback; steer requires bridge queue/interruption policy | approval requests and turn interruption; steer requires a new turn or bridge policy | adapter-specific; unset until mapped |
| reasoning, sessionSearch, images | yes | stream events, bridge index, SDK multimodal input | reasoning/turn events, bridge index, attachment translation | adapter-specific; unset until mapped |
| hub | yes | no | no | no Hermes hub |

The first bridge slice implements authenticated text chat, local session metadata and transcripts, and Stop. Tools and approvals, images, jobs, model selection, fork, and delete remain disabled. See [bridge setup](../bridge/README.md).

For Claude Code, run a small authenticated bridge server around the Agent SDK. Map app sessions to SDK conversation IDs, `streamChat` to streamed SDK messages, tool/permission callbacks to tool and approval events, and stop to abort. Persist a session index and transcripts in the bridge if the SDK does not provide the app's paging, rename, pin, archive, or search semantics. The bridge must explicitly advertise false for jobs, hub, and any skill/toolset browsing or mid-run steering it has not implemented.

For Codex, run a bridge process that owns an app-server child and speaks JSON-RPC over its stdio. Map app sessions to threads, turns to `streamChat`, notifications to deltas/tool/approval events, and interruption to stop. The bridge handles authentication, reconnects, transcript paging, and app-side metadata such as titles and pin/archive flags. Codex app-server does not provide Hermes cron jobs or hub; session search, skill/toolset catalogs, and Hermes-style steer need bridge implementations before their capability flags can be true.
