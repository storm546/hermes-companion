# Claude Code bridge (first slice)

This bridge lets Hermes Companion use Claude Agent SDK for text conversations. It speaks the existing Hermes session, transcript, chat SSE, and stop paths. Tools, approval requests, images, jobs, and hub features are not supported yet. It does not change the Hermes connection.

Install `bridge/requirements.txt` in a dedicated Python environment. Set `CLAUDE_BRIDGE_TOKEN` to a random bearer token and `CLAUDE_BRIDGE_CWD` to the directory Claude may use. Run `python -m bridge.claude_bridge` from the repo root. The bridge binds only to `127.0.0.1:8792`; put an authenticated HTTPS or Tailscale proxy in front of it for phone access. Never expose the port directly.

Session titles, flags and phone-visible transcripts live in a private SQLite database at `~/.local/share/hermes-companion/claude-bridge.sqlite3` (override with `CLAUDE_BRIDGE_DB`). Claude SDK stores its own session history separately. This slice does not implement full deletion or forking; those operations must stay disabled in Android until SDK storage semantics are verified. No service is installed or started by this repository.

Run `python3 -m unittest -v bridge.test_claude_bridge` for bridge wire tests. No Claude login is needed for those tests.
