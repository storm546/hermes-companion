import http.client
import asyncio
import json
import sys
import tempfile
import threading
import time
import types
import unittest
from pathlib import Path
from unittest.mock import patch

from .claude_bridge import Bridge, Handler, Store, ThreadingHTTPServer, sdk_events


async def fake_runner(prompt, session_id, resume, system_message, cwd):
    yield "assistant.delta", {"delta": "Hello "}
    yield "assistant.delta", {"delta": prompt}
    yield "assistant.completed", {"content": "Hello " + prompt}


class BridgeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.store = Store(Path(self.tmp.name) / "bridge.sqlite3")
        self.bridge = Bridge(self.store, "test-token", self.tmp.name, fake_runner)
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.server.bridge = self.bridge
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.tmp.cleanup()

    def request(self, method, path, body=None, token="test-token"):
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=5)
        headers = {"Authorization": "Bearer " + token}
        if body is not None:
            body = json.dumps(body)
            headers["Content-Type"] = "application/json"
        conn.request(method, path, body, headers)
        response = conn.getresponse()
        data = response.read().decode()
        conn.close()
        return response.status, json.loads(data) if data else None

    def test_auth_and_session_paging_survive_restart(self):
        self.assertEqual(401, self.request("GET", "/api/sessions", token="bad")[0])
        status, created = self.request("POST", "/api/sessions", {"title": "One"})
        self.assertEqual(201, status)
        session_id = created["session"]["id"]
        self.assertEqual(400, self.request("POST", "/api/sessions", {"title": "One"})[0])
        self.assertEqual(session_id, Store(self.store.path).list(10, 0)[0]["id"])
        self.assertEqual([], self.request("GET", "/api/sessions?limit=1&offset=1")[1]["data"])

    def test_stream_saves_transcript_and_terminal_run(self):
        session_id = self.request("POST", "/api/sessions", {"title": "One"})[1]["session"]["id"]
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=5)
        conn.request("POST", "/api/sessions/" + session_id + "/chat/stream",
                     json.dumps({"input": "world"}), {"Authorization": "Bearer test-token"})
        response = conn.getresponse()
        self.assertEqual(200, response.status)
        events = response.read().decode()
        conn.close()
        self.assertIn("event: assistant.delta\ndata: {\"delta\": \"Hello \"}", events)
        self.assertIn("event: run.completed", events)
        run_id = json.loads(events.split("event: run.started\ndata: ")[1].split("\n")[0])["run_id"]
        self.assertEqual("completed", self.request("GET", "/v1/runs/" + run_id)[1]["status"])
        messages = self.request("GET", "/api/sessions/" + session_id + "/messages")[1]["data"]
        self.assertEqual(["user", "assistant"], [m["role"] for m in messages])
        self.assertEqual("Hello world", messages[1]["content"])

    def test_stop_cancels_active_turn(self):
        async def slow_runner(prompt, session_id, resume, system_message, cwd):
            import asyncio
            yield "assistant.delta", {"delta": "working"}
            await asyncio.sleep(30)

        self.bridge.runner = slow_runner
        session_id = self.request("POST", "/api/sessions", {"title": "One"})[1]["session"]["id"]
        events = []

        def stream():
            conn = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=5)
            conn.request("POST", "/api/sessions/" + session_id + "/chat/stream",
                         json.dumps({"input": "wait"}), {"Authorization": "Bearer test-token"})
            response = conn.getresponse()
            events.append(response.read().decode())
            conn.close()

        thread = threading.Thread(target=stream)
        thread.start()
        run_id = None
        for _ in range(50):
            with self.bridge.lock:
                if self.bridge.active:
                    run_id = next(iter(self.bridge.active))
                    break
            time.sleep(.02)
        self.assertIsNotNone(run_id)
        self.assertEqual(409, self.request("POST", "/api/sessions/" + session_id + "/chat/stream",
                                           {"input": "another turn"})[0])
        self.assertEqual(200, self.request("POST", "/v1/runs/" + run_id + "/stop", {})[0])
        thread.join(5)
        self.assertFalse(thread.is_alive())
        self.assertIn("event: run.cancelled", events[0])
        self.assertEqual("cancelled", self.request("GET", "/v1/runs/" + run_id)[1]["status"])


class SdkTranslationTest(unittest.TestCase):
    def test_partial_text_is_not_replayed_and_resume_uses_same_session(self):
        fake = types.ModuleType("claude_agent_sdk")
        options_seen = []

        class Options:
            def __init__(self, **values):
                options_seen.append(values)

        class SystemMessage:
            subtype = "init"
            data = {"session_id": "id-1"}

        class StreamEvent:
            def __init__(self, event):
                self.event = event

        class TextBlock:
            def __init__(self, text):
                self.text = text

        class AssistantMessage:
            content = [TextBlock("Hello world")]

        class ResultMessage:
            is_error = False
            result = "Hello world"

        async def query(prompt, options):
            yield SystemMessage()
            yield StreamEvent({"type": "content_block_delta", "delta": {"type": "text_delta", "text": "Hello"}})
            yield AssistantMessage()
            yield ResultMessage()

        for name, value in locals().copy().items():
            if name in {"Options", "StreamEvent", "TextBlock", "AssistantMessage", "ResultMessage", "SystemMessage", "query"}:
                setattr(fake, "ClaudeAgentOptions" if name == "Options" else name, value)

        async def collect(resume):
            return [event async for event in sdk_events("ask", "id-1", resume, "context", "/tmp")]

        with patch.dict(sys.modules, {"claude_agent_sdk": fake}):
            first = asyncio.run(collect(False))
            asyncio.run(collect(True))
        self.assertEqual(("session.started", {"session_id": "id-1"}), first[0])
        self.assertEqual(["Hello", " world"], [body["delta"] for name, body in first if name == "assistant.delta"])
        self.assertEqual("id-1", options_seen[0]["session_id"])
        self.assertEqual("id-1", options_seen[1]["resume"])
        self.assertEqual([], options_seen[0]["tools"])


class BridgeRecoveryTest(unittest.TestCase):
    def test_first_failure_retries_without_resuming_missing_session(self):
        with tempfile.TemporaryDirectory() as root:
            store = Store(Path(root) / "bridge.sqlite3")
            session = store.create("Recovery")["id"]
            resumes = []

            async def runner(prompt, session_id, resume, system_message, cwd):
                resumes.append(resume)
                if len(resumes) == 1:
                    raise RuntimeError("SDK failed before creating a session")
                yield "session.started", {"session_id": session_id}
                yield "assistant.completed", {"content": "Recovered"}

            bridge = Bridge(store, "test-token", root, runner)
            for attempt in range(3):
                self.assertTrue(bridge.reserve(session))
                bridge.stream(session, "hello", "", lambda *_: None)
                self.assertEqual(attempt > 0, bool(store.get(session)["resumed"]))
                self.assertNotIn(session, bridge.active_sessions)
            self.assertEqual([False, False, True], resumes)
            self.assertEqual("Recovered", store.messages(session, 10, 0)[-1]["content"])

    def test_confirmed_session_remains_resumable_after_later_failure(self):
        with tempfile.TemporaryDirectory() as root:
            store = Store(Path(root) / "bridge.sqlite3")
            session = store.create("Confirmed")["id"]
            resumes = []

            async def runner(prompt, session_id, resume, system_message, cwd):
                resumes.append(resume)
                yield "session.started", {"session_id": session_id}
                raise RuntimeError("Failure after SDK init")

            bridge = Bridge(store, "test-token", root, runner)
            for _ in range(2):
                self.assertTrue(bridge.reserve(session))
                bridge.stream(session, "hello", "", lambda *_: None)
            self.assertEqual([False, True], resumes)


if __name__ == "__main__":
    unittest.main()
