import argparse
import http.client
import json
from pathlib import Path
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from uuid import uuid4

from server.__main__ import DemoServer


class ContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        cls.root = Path(cls.temp.name)
        cls.tls = cls.root / "tls"
        subprocess.run([sys.executable, "-m", "server.tls", "--dir", str(cls.tls)], check=True,
                       stdout=subprocess.DEVNULL)
        cls.trust = ssl.create_default_context(cafile=str(cls.tls / "CorpGuide-CA.crt"))

    def serve(self, state=None, **options):
        config = dict(host="127.0.0.1", port=0, state=state or self.root / f"{uuid4()}.db",
                      large=False, revision=1, session_seconds=3600, offline_seconds=300,
                      drop_feedback_once=False, invalid_delta=False)
        config.update(options)
        server = DemoServer(argparse.Namespace(**config))
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(self.tls / "server.crt", self.tls / "server.key")
        server.socket = context.wrap_socket(server.socket, server_side=True)
        worker = threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)
        worker.start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server

    def call(self, server, path, *, token=None, body=None, raw=False, identity=None):
        headers = {}
        if not raw:
            headers["X-CorpGuide-Server"] = identity or server.server_id
        if token:
            headers["Authorization"] = "Bearer " + token
        if body is not None:
            headers["Content-Type"] = "application/json; charset=utf-8"
        with_connection = http.client.HTTPSConnection("127.0.0.1", server.server_port, context=self.trust, timeout=5)
        try:
            with_connection.request("POST" if body is not None else "GET", f"/api/v1/{path}",
                                    json.dumps(body).encode() if body is not None else None, headers)
            response = with_connection.getresponse()
            return response.status, json.loads(response.read())
        finally:
            with_connection.close()

    def login(self, server, login="employee"):
        code, result = self.call(server, "login", body={"login": login, "password": "CorpGuideDemo!"})
        self.assertEqual(code, 200)
        return result

    def test_auth_failure_logout_and_server_identity(self):
        server = self.serve()
        code, meta = self.call(server, "meta", raw=True)
        self.assertEqual((code, meta["apiVersion"]), (200, 1))
        self.assertEqual(self.call(server, "login", body={"login": "employee", "password": "wrong"})[0], 401)
        session = self.login(server)
        token = session["token"]
        self.assertEqual(self.call(server, "meta", token=token, raw=True)[0], 400)
        self.assertEqual(self.call(server, "me", token=token, identity=str(uuid4()))[0], 409)
        other = self.serve()
        self.assertNotEqual(meta["serverId"], other.server_id)
        self.assertEqual(self.call(other, "me", token=token)[0], 401)
        self.assertEqual(self.call(server, "logout", token=token, body={})[0], 200)
        self.assertEqual(self.call(server, "me", token=token)[0], 401)

    def test_role_visibility_and_media_not_in_cache(self):
        server = self.serve()
        basic = self.login(server)["token"]
        editor = self.login(server, "editor")["token"]
        self.assertEqual(self.call(server, "objects/m-review", token=basic)[0], 404)
        self.assertEqual(self.call(server, "objects/m-review", token=editor)[0], 200)
        self.assertIs(self.call(server, "objects/e-andreeva", token=basic)[1]["active"], False)
        self.assertEqual(self.call(server, "feedback", token=basic)[0], 403)
        self.assertEqual(self.call(server, "feedback", token=editor), (200, {"entries": []}))
        _, snapshot = self.call(server, "sync", token=editor)
        self.assertFalse({"m-review", "m-remote"} & {entry["id"] for entry in snapshot["changed"]})
        _, resolved = self.call(server, "resolve", token=basic, body={"ids": ["m-review", "m-first-day"]})
        self.assertEqual([item["id"] for item in resolved["entries"]], ["m-first-day"])

    def test_expiry_and_offline_policy(self):
        server = self.serve(session_seconds=2, offline_seconds=1)
        session = self.login(server)
        token = session["token"]
        _, item = self.call(server, "objects/e-orlov", token=token)
        self.assertLessEqual(item["offlineUntil"], session["expiresAt"])
        time.sleep(2.05)
        self.assertEqual(self.call(server, "me", token=token)[0], 401)

    def test_delta_updates_and_deletes_and_keeps_stable_identity(self):
        server1 = self.serve(revision=1)
        session = self.login(server1)
        token = session["token"]
        snapshot = self.call(server1, "sync?since=0", token=token)[1]
        self.assertTrue(snapshot["full"])
        self.assertEqual(snapshot["version"], 1)
        self.assertTrue(any(x["id"] == "m-room" for x in snapshot["changed"]))
        server2 = self.serve(state=server1.config.state, revision=2)
        self.assertEqual(server1.server_id, server2.server_id)
        delta = self.call(server2, "sync?since=1&section=EMPLOYEE", token=token)[1]
        self.assertFalse(delta["full"])
        self.assertEqual(delta["version"], 2)
        self.assertEqual(delta["deleted"], ["m-room"])
        self.assertEqual([x["id"] for x in delta["changed"]], ["e-orlov"])
        self.assertEqual(self.call(server2, "objects/m-room", token=token)[0], 404)
        self.assertFalse(self.call(server2, "sync?since=2", token=token)[1]["significant"])

    def test_uncertain_feedback_repeats_same_operation(self):
        server = self.serve(drop_feedback_once=True)
        token = self.login(server)["token"]
        payload = {"key": str(uuid4()), "objectId": "e-orlov", "version": 1, "text": "Исправьте номер кабинета"}
        with self.assertRaises(http.client.RemoteDisconnected):
            self.call(server, "feedback", token=token, body=payload)
        status, accepted = self.call(server, "feedback", token=token, body=payload)
        self.assertEqual(status, 200)
        self.assertEqual(self.call(server, "feedback", token=token, body=payload)[1], accepted)
        self.assertEqual(self.call(server, "feedback", token=token, body=payload | {"text": "Другое сообщение"})[0], 409)
        editor = self.login(server, "editor")["token"]
        messages = self.call(server, "feedback", token=editor)[1]["entries"]
        self.assertEqual([m["id"] for m in messages], [accepted["id"]])

    def test_large_catalog_and_filtered_search(self):
        server = self.serve(large=True)
        token = self.login(server)["token"]
        rows = self.call(server, "sync", token=token)[1]["changed"]
        self.assertEqual(sum(r["kind"] == "EMPLOYEE" for r in rows), 10_000)
        self.assertEqual(sum(r["kind"] == "MATERIAL" for r in rows), 5_000)
        for query, expected in (
            ("q=00001&kind=EMPLOYEE", "e-load-00001"),
            ("q=person00001%40sever.example", "e-load-00001"),
            ("q=00001&kind=MATERIAL", "m-load-00001"),
            ("q=4872001202&kind=EMPLOYEE", "e-orlov"),
        ):
            with self.subTest(query=query):
                result = self.call(server, "search?" + query, token=token)[1]["entries"]
                self.assertIn(expected, [x["id"] for x in result])
        page = self.call(server, "search?kind=EMPLOYEE&department=d-it&offset=40", token=token)[1]
        self.assertEqual(len(page["entries"]), 40)
        self.assertTrue(page["more"])


if __name__ == "__main__":
    unittest.main()
