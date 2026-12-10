import argparse
from concurrent.futures import ThreadPoolExecutor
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

    def call(self, server, path, *, token=None, body=None, raw=False, identity=None, method=None):
        headers = {}
        if not raw:
            headers["X-CorpGuide-Server"] = identity or server.server_id
        if token:
            headers["Authorization"] = "Bearer " + token
        if body is not None:
            headers["Content-Type"] = "application/json; charset=utf-8"
        with_connection = http.client.HTTPSConnection("127.0.0.1", server.server_port, context=self.trust, timeout=5)
        try:
            with_connection.request(method or ("POST" if body is not None else "GET"), f"/api/v1/{path}",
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

    def test_editor_creates_edits_and_synchronizes_employee_cards(self):
        server = self.serve()
        token = self.login(server, "editor")["token"]
        create = dict(key=str(uuid4()), title="Карина Миронова", summary="Специалист поддержки",
                      departmentId="d-it", phone="+7 (4872) 00-12-07", email="k.mironova@sever.example",
                      location="Главный офис, кабинет 201", workStatus="WORKING")
        for role in ("employee", "manager", "admin"):
            forbidden = self.login(server, role)["token"]
            with self.subTest(role=role):
                self.assertEqual(self.call(server, "employees", token=forbidden, body=create)[0], 403)
                self.assertEqual(self.call(server, "employees/e-orlov", token=forbidden, method="PUT",
                                           body=create | {"expectedVersion": 1})[0], 403)

        reader = self.login(server)["token"]
        self.assertEqual(self.call(server, "employees", token=token, body=create | {"phone": "abc"})[0], 422)
        self.assertEqual(self.call(server, "employees", token=token, body=create | {"departmentId": "e-orlov"})[0], 422)
        status, created = self.call(server, "employees", token=token, body=create)
        self.assertEqual(status, 200)
        id = created["id"]
        replay = self.call(server, "employees", token=token, body=create)[1]
        self.assertEqual((replay["id"], replay["version"]), (id, created["version"]))
        self.assertEqual(self.call(server, "employees", token=token, body=create | {"summary": "Другая должность"})[0], 409)

        update = create | {"key": str(uuid4()), "expectedVersion": created["version"],
                           "phone": "+7 (4872) 00-12-08", "workStatus": "SICK_LEAVE"}
        self.assertEqual(self.call(server, "employees/d-it", token=token, body=update, method="PUT")[0], 404)
        status, changed = self.call(server, f"employees/{id}", token=token, body=update, method="PUT")
        self.assertEqual(status, 200)
        self.assertEqual(changed["workStatus"], "SICK_LEAVE")
        self.assertEqual(self.call(server, f"employees/{id}", token=token, body=update, method="PUT")[1]["version"],
                         changed["version"])
        self.assertEqual(self.call(server, f"employees/{id}", token=token, method="PUT",
                                   body=update | {"key": str(uuid4())})[1]["code"], "OBJECT_CHANGED")
        search = self.call(server, "search?q=4872001208&kind=EMPLOYEE", token=reader)[1]["entries"]
        self.assertEqual([item["id"] for item in search], [id])
        delta = self.call(server, "sync?since=1", token=reader)[1]
        self.assertEqual(delta["version"], changed["version"])
        self.assertEqual([(item["id"], item["workStatus"]) for item in delta["changed"]], [(id, "SICK_LEAVE")])

        restarted = self.serve(state=server.config.state)
        persisted = self.call(restarted, f"objects/{id}", token=reader)[1]
        self.assertEqual((persisted["phone"], persisted["workStatus"]), (update["phone"], "SICK_LEAVE"))
        with ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(lambda phone: self.call(restarted, f"employees/{id}", token=token,
                method="PUT", body=update | {"key": str(uuid4()), "expectedVersion": changed["version"], "phone": phone}
            ), ("1209", "1210")))
        self.assertEqual(sorted(status for status, _ in results), [200, 409])

    def test_fixture_update_after_mobile_change_preserves_editor_data(self):
        server = self.serve()
        token = self.login(server, "editor")["token"]
        form = dict(key=str(uuid4()), expectedVersion=1, title="Илья Орлов", summary="Инженер",
                    departmentId="d-it", phone="1211", email="", location="Кабинет 301", workStatus="WORKING")
        status, saved = self.call(server, "employees/e-orlov", token=token, body=form, method="PUT")
        self.assertEqual(status, 200)
        revision_two = self.serve(state=server.config.state, revision=2)
        delta = self.call(revision_two, f"sync?since={saved['version']}", token=token)[1]
        self.assertGreater(delta["version"], saved["version"])
        self.assertEqual(delta["deleted"], ["m-room"])
        self.assertEqual(self.call(revision_two, "objects/e-orlov", token=token)[1]["location"], "Кабинет 301")

    def test_editor_updates_reference_cards_and_changes_are_synchronized(self):
        server = self.serve()
        editor = self.login(server, "editor")["token"]
        readers = [self.login(server, role)["token"] for role in ("employee", "manager", "admin")]
        fixtures = {
            "d-it": ("DEPARTMENT", "ИТ-поддержка", {"location": "Кабинет 302",
                                                      "parentId": "d-company", "leaderId": "e-orlov"}),
            "m-helpdesk": ("MATERIAL", "Новый сервис поддержки", {"departmentId": "d-ops",
                                                               "link": "https://support.sever.example/portal"}),
            "l-office": ("LOCATION", "Офис на Справочной", {"location": "Справочная улица, 6",
                                                         "hours": "Пн–пт, 10:00–19:00", "leaderId": "e-orlov"}),
        }
        for id, (kind, title, fields) in fixtures.items():
            with self.subTest(id=id):
                route = f"objects/{id}"
                form = dict(key=str(uuid4()), expectedVersion=1, title=title, summary="Тест редактирования",
                            phone="+7 (4872) 00-14-19", email="help@sever.example", body="Описание\nВторой абзац") | fields
                for reader in readers:
                    self.assertEqual(self.call(server, route, token=reader, method="PUT", body=form)[0], 403)
                status, saved = self.call(server, route, token=editor, method="PUT", body=form)
                self.assertEqual(status, 200)
                self.assertEqual((saved["id"], saved["kind"], saved["title"]), (id, kind, title))
                self.assertEqual(saved["body"], form["body"])
                self.assertEqual({key: saved[key] for key in fields}, fields)
                replay = self.call(server, route, token=editor, method="PUT", body=form)[1]
                self.assertEqual(replay["version"], saved["version"])
                stale = self.call(server, route, token=editor, method="PUT", body=form | {"key": str(uuid4())})
                self.assertEqual((stale[0], stale[1]["code"]), (409, "OBJECT_CHANGED"))
                self.assertEqual(self.call(server, route, token=readers[0])[1]["title"], title)

        restarted = self.serve(state=server.config.state)
        changed = self.call(restarted, "sync?since=1", token=readers[0])[1]["changed"]
        self.assertEqual({entry["id"]: entry["title"] for entry in changed},
                         {id: data[1] for id, data in fixtures.items()})
        self.assertEqual(self.call(restarted, "objects/m-helpdesk", token=readers[0])[1]["category"], "Сервисы")

    def test_rejects_incompatible_cards_references_and_service_links(self):
        server = self.serve()
        token = self.login(server, "editor")["token"]
        common = dict(expectedVersion=1, title="Карточка", summary="", phone="", email="", body="")
        for id, fields, code in (
            ("m-first-day", {}, 404),
            ("e-orlov", {}, 404),
            ("d-company", {"location": "", "parentId": "d-it", "leaderId": ""}, 422),
            ("l-office", {"location": "Адрес", "hours": "", "leaderId": "d-it"}, 422),
            ("m-helpdesk", {"departmentId": "", "link": "http://support.sever.example"}, 422),
        ):
            with self.subTest(id=id):
                response = self.call(server, f"objects/{id}", token=token, method="PUT",
                                     body=common | fields | {"key": str(uuid4())})
                self.assertEqual(response[0], code)
        sync = self.call(server, "sync?since=1", token=token)[1]
        self.assertEqual((sync["version"], sync["changed"]), (1, []))
        status, card = self.call(server, "objects/m-helpdesk", token=token, method="PUT",
                                 body=common | {"key": str(uuid4()), "departmentId": "",
                                                "link": "HTTPS://support.sever.example"})
        self.assertEqual((status, card["link"]), (200, "https://support.sever.example"))

    def test_fixture_deletion_still_applies_to_an_edited_service(self):
        server = self.serve()
        token = self.login(server, "editor")["token"]
        form = dict(key=str(uuid4()), expectedVersion=1, title="Бронирование комнаты", summary="", phone="",
                    email="", body="", departmentId="d-ops", link="")
        status, saved = self.call(server, "objects/m-room", token=token, method="PUT", body=form)
        self.assertEqual(status, 200)
        restarted = self.serve(state=server.config.state, revision=2)
        delta = self.call(restarted, f"sync?since={saved['version']}", token=token)[1]
        self.assertEqual(delta["deleted"], ["m-room"])
        self.assertNotIn("m-room", [item["id"] for item in delta["changed"]])
        self.assertEqual(self.call(restarted, "objects/m-room", token=token)[0], 404)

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
