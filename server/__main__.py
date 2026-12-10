import argparse
from contextlib import closing, contextmanager
import hashlib
import hmac
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import secrets
import socket
import sqlite3
import ssl
import time
from urllib.parse import parse_qs, unquote, urlsplit
from uuid import UUID, uuid4

from .catalog import dataset
from .directory_store import ApiError, DirectoryStore

ACCOUNTS = {
    "employee": dict(userId="u-employee", name="Илья Орлов", departmentId="d-it", roles=["EMPLOYEE"]),
    "manager": dict(userId="u-manager", name="Анна Кузнецова", departmentId="d-it", roles=["EMPLOYEE", "MANAGER"]),
    "editor": dict(userId="u-editor", name="Софья Смирнова", departmentId="d-hr", roles=["EMPLOYEE", "EDITOR"]),
    "admin": dict(userId="u-admin", name="Администратор стенда", departmentId="d-it", roles=["EMPLOYEE", "ADMIN"]),
}


class DemoServer(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, config):
        super().__init__((config.host, config.port), Request)
        self.config = config
        self.directory = DirectoryStore(dataset(config.large))
        self.salt = secrets.token_bytes(32)
        self.password = self.hash_password(os.getenv("CORPGUIDE_DEMO_PASSWORD", "CorpGuideDemo!"))
        self.drop_feedback = config.drop_feedback_once
        with self.db() as db:
            db.executescript("""
                PRAGMA journal_mode=WAL;
                CREATE TABLE IF NOT EXISTS metadata (name TEXT PRIMARY KEY, value TEXT NOT NULL);
                CREATE TABLE IF NOT EXISTS sessions (
                    digest TEXT PRIMARY KEY, login TEXT NOT NULL, expires INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS feedback (
                    user_id TEXT NOT NULL, operation TEXT NOT NULL, object_id TEXT NOT NULL,
                    version INTEGER NOT NULL, text TEXT NOT NULL, id TEXT NOT NULL UNIQUE,
                    title TEXT NOT NULL, author TEXT NOT NULL, created INTEGER NOT NULL,
                    PRIMARY KEY (user_id, operation)
                );
            """)
            self.directory.initialize(db, config.revision)
            db.execute("INSERT OR IGNORE INTO metadata VALUES ('server_id', ?)", (str(uuid4()),))
            self.server_id = db.execute("SELECT value FROM metadata WHERE name='server_id'").fetchone()[0]

    @property
    def catalog(self):
        with self.db() as db:
            db.execute("BEGIN")
            return self.directory.snapshot(db)

    @contextmanager
    def db(self):
        with closing(sqlite3.connect(self.config.state, timeout=5)) as db, db:
            yield db

    def hash_password(self, value):
        return hashlib.pbkdf2_hmac("sha256", value.encode(), self.salt, 150_000)


def now():
    return int(time.time())


def digest(token):
    return hashlib.sha256(token.encode()).hexdigest()


class Request(BaseHTTPRequestHandler):
    server_version = "CorpGuideDemo/1"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def do_GET(self):
        self.handle_api()

    def do_POST(self):
        self.handle_api()

    def do_PUT(self):
        self.handle_api()

    def handle_api(self):
        try:
            path = urlsplit(self.path)
            result = self.dispatch(path.path, {key: values[-1] for key, values in parse_qs(path.query).items()})
            if result is None:
                self.close_connection = True
                self.connection.shutdown(socket.SHUT_RDWR)
                return
            self.send_json(200, result)
        except ApiError as e:
            self.close_connection = True
            self.send_json(e.status, {"code": e.code, "message": e.message})
        except (ValueError, KeyError, TypeError):
            self.send_json(400, {"code": "INVALID_REQUEST", "message": "Некорректные параметры запроса"})
        except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
            self.close_connection = True
        except sqlite3.Error:
            self.send_json(503, {"code": "TEMPORARY_FAILURE", "message": "Хранилище временно недоступно"})

    def send_json(self, status, result):
        data = json.dumps(result, ensure_ascii=False, separators=(",", ":")).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        if self.close_connection:
            self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(data)

    def payload(self, limit=8192):
        length = int(self.headers.get("Content-Length", 0))
        if not 0 < length <= limit:
            raise ValueError("Invalid request length")
        values = json.loads(self.rfile.read(length))
        if not isinstance(values, dict):
            raise ValueError("Expected object")
        return values

    def dispatch(self, path, query):
        verb = self.command
        server = self.server
        if verb == "GET" and path == "/api/v1/meta":
            if self.headers.get("Authorization"):
                raise ApiError(400, "PROBE_WITH_TOKEN", "Проверка адреса выполняется без токена")
            return dict(serverId=server.server_id, apiVersion=1)
        if verb == "GET" and path == "/openapi.json":
            return json.loads(Path(__file__).with_name("openapi.json").read_text(encoding="utf-8"))
        if self.headers.get("X-CorpGuide-Server") != server.server_id:
            raise ApiError(409, "SERVER_ID_MISMATCH", "Подключён другой сервер")
        if verb == "POST" and path == "/api/v1/login":
            return self.login()
        token, account, expires = self.authenticate()
        offline_until = min(expires, now() + server.config.offline_seconds)
        if verb == "POST" and path == "/api/v1/logout":
            self.payload()
            with server.db() as db:
                db.execute("DELETE FROM sessions WHERE digest=?", (digest(token),))
            return {"revoked": True}
        if verb == "GET" and path == "/api/v1/me":
            return account | {"expiresAt": expires, "serverId": server.server_id}
        if verb == "GET" and path == "/api/v1/sync":
            base = int(query.get("since", 0))
            if base < 0:
                raise ValueError("Invalid version")
            if server.config.invalid_delta and base:
                return dict(baseVersion=base, version=base+1, full=False, significant=True,
                            changed=[], deleted=[""])
            return server.catalog.changes(base, account, offline_until)
        if verb == "GET" and path == "/api/v1/search":
            if not (0 <= int(query.get("offset", 0)) <= 100_000 and 1 <= int(query.get("limit", 40)) <= 100):
                raise ValueError("Invalid page")
            return server.catalog.search(query, account, offline_until)
        if verb == "GET" and path.startswith("/api/v1/objects/"):
            id = unquote(path.rsplit("/", 1)[-1])
            catalog = server.catalog
            item = catalog.get(id, account)
            if item is None:
                raise ApiError(404, "OBJECT_UNAVAILABLE", "Объект недоступен")
            return catalog.wire(item, offline_until)
        employee_write = (verb, path) == ("POST", "/api/v1/employees") or (
            verb == "PUT" and path.startswith("/api/v1/employees/"))
        reference_write = verb == "PUT" and path.startswith("/api/v1/objects/")
        if employee_write or reference_write:
            id = unquote(path.rsplit("/", 1)[-1]) if verb == "PUT" else None
            payload = self.payload(limit=65_536) if reference_write else self.payload()
            with server.db() as db:
                item = server.directory.save(db, account, payload, id, employee=employee_write)
            return item | {"offlineUntil": offline_until if item["cacheable"] else 0}
        if verb == "POST" and path == "/api/v1/resolve":
            ids = self.payload()["ids"]
            if not isinstance(ids, list) or len(ids) > 80 or not all(isinstance(id, str) for id in ids):
                raise ValueError("Invalid object references")
            catalog = server.catalog
            return dict(entries=[catalog.wire(item, offline_until)
                                 for id in ids if (item := catalog.get(id, account))])
        if verb == "POST" and path == "/api/v1/feedback":
            return self.submit_feedback(account)
        if verb == "GET" and path == "/api/v1/feedback":
            if "EDITOR" not in account["roles"]:
                raise ApiError(403, "ACCESS_DENIED", "Недостаточно прав")
            return self.inbox(account)
        raise ApiError(404, "UNKNOWN_ENDPOINT", "Операция API не найдена")

    def login(self):
        values = self.payload()
        login = str(values["login"]).strip().lower()
        password = str(values["password"])
        matches = hmac.compare_digest(self.server.hash_password(password), self.server.password)
        if login not in ACCOUNTS or not matches:
            raise ApiError(401, "INVALID_CREDENTIALS", "Неверный логин или пароль")
        token = secrets.token_urlsafe(32)
        expires = now() + self.server.config.session_seconds
        with self.server.db() as db:
            db.execute("DELETE FROM sessions WHERE expires<=?", (now(),))
            db.execute("INSERT INTO sessions VALUES (?,?,?)", (digest(token), login, expires))
        return ACCOUNTS[login] | {"token": token, "expiresAt": expires, "serverId": self.server.server_id}

    def authenticate(self):
        scheme, _, token = self.headers.get("Authorization", "").partition(" ")
        if scheme != "Bearer" or not token:
            raise ApiError(401, "SESSION_REQUIRED", "Требуется вход")
        with self.server.db() as db:
            row = db.execute("SELECT login, expires FROM sessions WHERE digest=?", (digest(token),)).fetchone()
        if row is None or row[1] <= now():
            raise ApiError(401, "SESSION_EXPIRED", "Сессия истекла. Войдите снова")
        return token, ACCOUNTS[row[0]], row[1]

    def submit_feedback(self, account):
        payload = self.payload()
        operation = str(UUID(payload["key"]))
        text = str(payload["text"]).strip()
        id = str(payload["objectId"])
        version = int(payload["version"])
        if not 3 <= len(text) <= 1500:
            raise ApiError(422, "INVALID_TEXT", "Введите от 3 до 1500 символов")
        with self.server.db() as db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute(
                "SELECT object_id, version, text, id FROM feedback WHERE user_id=? AND operation=?",
                (account["userId"], operation)
            ).fetchone()
            if row:
                if row[:3] != (id, version, text):
                    raise ApiError(409, "OPERATION_CONFLICT", "Ключ уже использован для другого обращения")
                return dict(id=row[3], status="Новое")
            item = self.server.directory.snapshot(db).get(id, account)
            if not item:
                raise ApiError(404, "OBJECT_UNAVAILABLE", "Запись недоступна для обратной связи")
            if version != item["version"]:
                raise ApiError(409, "OBJECT_CHANGED", "Запись обновилась. Откройте её снова")
            message = str(uuid4())
            db.execute("INSERT INTO feedback VALUES (?,?,?,?,?,?,?,?,?)", (
                account["userId"], operation, id, version, text, message, item["title"], account["name"], now()
            ))
        if self.server.drop_feedback:
            self.server.drop_feedback = False
            return None
        return dict(id=message, status="Новое")

    def inbox(self, account):
        with self.server.db() as db:
            rows = db.execute(
                "SELECT id, object_id, title, author, text, created FROM feedback ORDER BY created DESC, id LIMIT 200"
            ).fetchall()
        catalog = self.server.catalog
        return dict(entries=[dict(id=id, objectId=obj, objectTitle=title, author=author,
                                  text=text, createdAt=created, status="Новое")
                             for id, obj, title, author, text, created in rows
                             if catalog.get(obj, account)])


def main():
    parser = argparse.ArgumentParser(description="Демонстрационный HTTPS API CorpGuide")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8443)
    parser.add_argument("--cert", type=Path, default=Path(".demo/tls/server.crt"))
    parser.add_argument("--key", type=Path, default=Path(".demo/tls/server.key"))
    parser.add_argument("--state", type=Path, default=Path(".demo/stand.sqlite3"))
    parser.add_argument("--large", action="store_true")
    parser.add_argument("--revision", type=int, choices=[1, 2], default=1)
    parser.add_argument("--session-seconds", type=int, default=8 * 3600)
    parser.add_argument("--offline-seconds", type=int, default=4 * 3600)
    parser.add_argument("--drop-feedback-once", action="store_true")
    parser.add_argument("--invalid-delta", action="store_true")
    args = parser.parse_args()
    args.state.parent.mkdir(parents=True, exist_ok=True)
    with DemoServer(args) as service:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        context.load_cert_chain(args.cert, args.key)
        service.socket = context.wrap_socket(service.socket, server_side=True)
        print(f"CorpGuide Demo · {args.host}:{service.server_port} · {service.server_id}", flush=True)
        service.serve_forever()


if __name__ == "__main__":
    main()
