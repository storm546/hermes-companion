"""Authenticated, loopback-only Hermes wire bridge for Claude Agent SDK turns."""

import asyncio
import hmac
import json
import os
import sqlite3
import threading
import time
import uuid
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit


async def sdk_events(prompt, session_id, resume, system_message, cwd):
    """Translate Claude's streamed text into the events HermesApi already reads."""
    from claude_agent_sdk import (AssistantMessage, ClaudeAgentOptions, ResultMessage,
                                  StreamEvent, SystemMessage, TextBlock, query)

    options = ClaudeAgentOptions(
        cwd=str(cwd), session_id=None if resume else session_id,
        resume=session_id if resume else None, include_partial_messages=True,
        tools=[],  # Tool permissions/approval translation is a later milestone.
        system_prompt={"type": "custom", "prompt": system_message, "snapshot": False}
        if system_message else None,
    )
    partial = ""
    last_text = ""
    async for message in query(prompt=prompt, options=options):
        if isinstance(message, SystemMessage) and message.subtype == "init":
            yield "session.started", {"session_id": message.data.get("session_id", session_id)}
        elif isinstance(message, StreamEvent):
            event = message.event
            delta = event.get("delta", {})
            if event.get("type") == "content_block_delta" and delta.get("type") == "text_delta":
                text = delta.get("text", "")
                partial += text
                if text:
                    yield "assistant.delta", {"delta": text}
        elif isinstance(message, AssistantMessage):
            text = "\n".join(block.text for block in message.content if isinstance(block, TextBlock))
            if text:
                if text.startswith(partial):
                    remainder = text[len(partial):]
                    if remainder:
                        yield "assistant.delta", {"delta": remainder}
                elif not partial:
                    yield "assistant.delta", {"delta": text}
                last_text = text
                yield "assistant.completed", {"content": text}
            partial = ""
        elif isinstance(message, ResultMessage):
            if message.is_error:
                raise RuntimeError(message.result or "Claude turn failed")
            if message.result and not last_text:
                yield "assistant.delta", {"delta": message.result}
                yield "assistant.completed", {"content": message.result}


class Store:
    def __init__(self, path):
        self.path = Path(path)
        self.path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        with self.db() as db:
            db.executescript("""
                CREATE TABLE IF NOT EXISTS sessions (
                    id TEXT PRIMARY KEY, title TEXT UNIQUE NOT NULL,
                    updated REAL NOT NULL, pinned INTEGER NOT NULL DEFAULT 0,
                    archived INTEGER NOT NULL DEFAULT 0, unread INTEGER NOT NULL DEFAULT 0,
                    resumed INTEGER NOT NULL DEFAULT 0);
                CREATE TABLE IF NOT EXISTS messages (
                    id INTEGER PRIMARY KEY, session_id TEXT NOT NULL, role TEXT NOT NULL,
                    content TEXT NOT NULL, timestamp REAL NOT NULL);
                CREATE INDEX IF NOT EXISTS messages_session ON messages(session_id, id);
                CREATE TABLE IF NOT EXISTS runs (
                    id TEXT PRIMARY KEY, session_id TEXT NOT NULL,
                    status TEXT NOT NULL, output TEXT NOT NULL DEFAULT '');
            """)
        self.path.chmod(0o600)

    @contextmanager
    def db(self):
        db = sqlite3.connect(self.path, timeout=30)
        db.row_factory = sqlite3.Row
        try:
            with db:
                yield db
        finally:
            db.close()

    def create(self, title):
        session_id = str(uuid.uuid4())
        with self.db() as db:
            db.execute("INSERT INTO sessions(id,title,updated) VALUES(?,?,?)",
                       (session_id, title, time.time()))
        return self.get(session_id)

    def get(self, session_id):
        with self.db() as db:
            row = db.execute("SELECT * FROM sessions WHERE id=?", (session_id,)).fetchone()
            if row is None:
                return None
            latest = db.execute("SELECT content FROM messages WHERE session_id=? ORDER BY id DESC LIMIT 1",
                                (session_id,)).fetchone()
            count = db.execute("SELECT COUNT(*) FROM messages WHERE session_id=?", (session_id,)).fetchone()[0]
        item = dict(row)
        item.update(source="api_server", model="Claude Code", preview=latest[0][:160] if latest else "",
                    message_count=count, tool_call_count=0, last_active=row["updated"])
        for flag in ("pinned", "archived", "unread"):
            item[flag] = bool(item[flag])
        return item

    def list(self, limit, offset, title=None):
        with self.db() as db:
            if title is None:
                rows = db.execute("SELECT id FROM sessions ORDER BY pinned DESC, updated DESC LIMIT ? OFFSET ?",
                                  (limit, offset)).fetchall()
            else:
                rows = db.execute("SELECT id FROM sessions WHERE title=? LIMIT ? OFFSET ?",
                                  (title, limit, offset)).fetchall()
        return [self.get(row[0]) for row in rows]

    def patch(self, session_id, changes):
        allowed = {"title", "pinned", "archived", "unread"}
        changes = {key: value for key, value in changes.items() if key in allowed}
        if not changes or self.get(session_id) is None:
            return None
        if "title" in changes and (not isinstance(changes["title"], str) or not changes["title"].strip()):
            raise ValueError("title required")
        with self.db() as db:
            db.execute("UPDATE sessions SET " + ",".join(f"{key}=?" for key in changes) + " WHERE id=?",
                       (*changes.values(), session_id))
        return self.get(session_id)

    def add_message(self, session_id, role, content):
        now = time.time()
        with self.db() as db:
            db.execute("INSERT INTO messages(session_id,role,content,timestamp) VALUES(?,?,?,?)",
                       (session_id, role, content, now))
            db.execute("UPDATE sessions SET updated=? WHERE id=?", (now, session_id))

    def mark_resumed(self, session_id):
        """Only SDK evidence of session creation makes a subsequent turn resumable."""
        with self.db() as db:
            db.execute("UPDATE sessions SET resumed=1 WHERE id=?", (session_id,))

    def messages(self, session_id, limit, offset):
        with self.db() as db:
            rows = db.execute("SELECT * FROM messages WHERE session_id=? ORDER BY id DESC LIMIT ? OFFSET ?",
                              (session_id, limit, offset)).fetchall()
        return [dict(row) for row in reversed(rows)]

    def run(self, run_id, session_id, status, output=""):
        with self.db() as db:
            db.execute("INSERT INTO runs(id,session_id,status,output) VALUES(?,?,?,?) "
                       "ON CONFLICT(id) DO UPDATE SET status=excluded.status,output=excluded.output",
                       (run_id, session_id, status, output))

    def get_run(self, run_id):
        with self.db() as db:
            row = db.execute("SELECT * FROM runs WHERE id=?", (run_id,)).fetchone()
        return dict(row) if row else None


class Bridge:
    def __init__(self, store, token, cwd, runner=sdk_events):
        if not token:
            raise ValueError("CLAUDE_BRIDGE_TOKEN is required")
        self.store, self.token, self.cwd, self.runner = store, token, Path(cwd), runner
        if not self.cwd.is_dir():
            raise ValueError("CLAUDE_BRIDGE_CWD must name an existing directory")
        self.active = {}
        self.active_sessions = set()
        self.lock = threading.Lock()

    def reserve(self, session_id):
        with self.lock:
            if session_id in self.active_sessions:
                return False
            self.active_sessions.add(session_id)
            return True

    def stop(self, run_id):
        with self.lock:
            active = self.active.get(run_id)
        if active is None:
            return False
        loop, task = active
        loop.call_soon_threadsafe(task.cancel)
        return True

    def stream(self, session_id, prompt, system_message, emit):
        session = self.store.get(session_id)
        if session is None:
            raise KeyError("session not found")
        run_id = str(uuid.uuid4())
        self.store.run(run_id, session_id, "running")
        self.store.add_message(session_id, "user", prompt)
        final = ""

        async def execute():
            nonlocal final
            task = asyncio.current_task()
            with self.lock:
                self.active[run_id] = (asyncio.get_running_loop(), task)
            try:
                emit("run.started", {"run_id": run_id})
                async for name, data in self.runner(prompt, session_id, bool(session["resumed"]),
                                                     system_message, self.cwd):
                    if name in {"session.started", "assistant.delta", "assistant.completed"} and not session["resumed"]:
                        self.store.mark_resumed(session_id)
                        session["resumed"] = True
                    if name == "session.started":
                        continue  # Internal SDK lifecycle evidence, not a Hermes stream event.
                    if name == "assistant.completed":
                        final = data.get("content", final)
                    emit(name, data)
                self.store.run(run_id, session_id, "completed", final)
                if final:
                    self.store.add_message(session_id, "assistant", final)
                emit("run.completed", {"output": final, "session_id": session_id})
            except asyncio.CancelledError:
                self.store.run(run_id, session_id, "cancelled", final)
                emit("run.cancelled", {"output": final, "session_id": session_id})
            except Exception as exc:
                self.store.run(run_id, session_id, "failed", final)
                emit("error", {"message": str(exc)})
            finally:
                with self.lock:
                    self.active.pop(run_id, None)
                    self.active_sessions.discard(session_id)

        asyncio.run(execute())


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, format, *args):
        pass  # Prompts, tokens and paths never reach access logs.

    @property
    def bridge(self):
        return self.server.bridge

    def reply(self, status, body):
        data = json.dumps(body).encode()
        self.close_connection = True
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def body(self):
        length = int(self.headers.get("Content-Length", "0"))
        if length < 0 or length > 1_000_000:
            raise ValueError("request body too large")
        body = json.loads(self.rfile.read(length) or b"{}")
        if not isinstance(body, dict):
            raise ValueError("JSON object required")
        return body

    def route(self):
        supplied = self.headers.get("Authorization", "")
        if not hmac.compare_digest(supplied, "Bearer " + self.bridge.token):
            return self.reply(401, {"error": "unauthorized"})
        parsed = urlsplit(self.path)
        parts = parsed.path.strip("/").split("/")
        args = parse_qs(parsed.query)
        store = self.bridge.store
        try:
            if self.command == "GET" and parts == ["v1", "capabilities"]:
                return self.reply(200, {"platform": "Claude Code bridge"})
            if self.command == "GET" and parts == ["api", "sessions"]:
                limit = max(1, min(200, int(args.get("limit", [100])[0])))
                offset = max(0, int(args.get("offset", [0])[0]))
                title = args.get("title", [None])[0]
                return self.reply(200, {"data": store.list(limit, offset, title)})
            if self.command == "POST" and parts == ["api", "sessions"]:
                title = self.body().get("title", "New conversation")
                if not isinstance(title, str) or not title.strip():
                    raise ValueError("title required")
                try:
                    return self.reply(201, {"session": store.create(title.strip())})
                except sqlite3.IntegrityError:
                    return self.reply(400, {"error": {"message": "Title already in use"}})
            if len(parts) >= 3 and parts[:2] == ["api", "sessions"]:
                session_id = parts[2]
                if store.get(session_id) is None:
                    return self.reply(404, {"error": "session not found"})
                if self.command == "GET" and len(parts) == 3:
                    return self.reply(200, {"session": store.get(session_id)})
                if self.command == "PATCH" and len(parts) == 3:
                    return self.reply(200, {"session": store.patch(session_id, self.body())})
                if self.command == "GET" and parts[3:] == ["messages"]:
                    limit = max(1, min(200, int(args.get("limit", [120])[0])))
                    offset = max(0, int(args.get("offset", [0])[0]))
                    return self.reply(200, {"data": store.messages(session_id, limit, offset)})
                if self.command == "POST" and parts[3:] == ["chat", "stream"]:
                    body = self.body()
                    prompt = body.get("input")
                    if not isinstance(prompt, str) or not prompt.strip():
                        raise ValueError("text input required; image input is not supported")
                    if not self.bridge.reserve(session_id):
                        return self.reply(409, {"error": "session already has an active turn"})
                    try:
                        self.send_response(200)
                        self.send_header("Content-Type", "text/event-stream")
                        self.send_header("Cache-Control", "no-store")
                        self.send_header("Connection", "close")
                        self.end_headers()
                        self.close_connection = True
                        connected = True

                        def emit(name, data):
                            nonlocal connected
                            if connected:
                                try:
                                    self.wfile.write(("event: " + name + "\ndata: " + json.dumps(data) + "\n\n").encode())
                                    self.wfile.flush()
                                except OSError:
                                    connected = False

                        self.bridge.stream(session_id, prompt, body.get("system_message", ""), emit)
                    finally:
                        with self.bridge.lock:
                            self.bridge.active_sessions.discard(session_id)
                    return
            if len(parts) == 3 and parts[:2] == ["v1", "runs"]:
                run = store.get_run(parts[2])
                return self.reply(200, run) if run else self.reply(404, {"error": "run not found"})
            if self.command == "POST" and len(parts) == 4 and parts[:2] == ["v1", "runs"] and parts[3] == "stop":
                return self.reply(200, {"status": "stopping"}) if self.bridge.stop(parts[2]) else self.reply(404, {"error": "run not active"})
            return self.reply(501, {"error": "unsupported bridge operation"})
        except (ValueError, TypeError, json.JSONDecodeError) as exc:
            return self.reply(400, {"error": str(exc)})

    do_GET = do_POST = do_PATCH = do_DELETE = route


def main():
    token = os.environ.get("CLAUDE_BRIDGE_TOKEN", "")
    cwd = os.environ.get("CLAUDE_BRIDGE_CWD", "")
    db = os.environ.get("CLAUDE_BRIDGE_DB", str(Path.home() / ".local/share/hermes-companion/claude-bridge.sqlite3"))
    bridge = Bridge(Store(db), token, cwd)
    server = ThreadingHTTPServer(("127.0.0.1", int(os.environ.get("CLAUDE_BRIDGE_PORT", "8792"))), Handler)
    server.bridge = bridge
    server.serve_forever()


if __name__ == "__main__":
    main()
