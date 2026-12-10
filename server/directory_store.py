import hashlib
import json
import re
import time
from urllib.parse import urlsplit
from uuid import UUID, uuid4

from .catalog import Catalog, entry


WORK_STATUSES = {"UNSPECIFIED", "WORKING", "SICK_LEAVE", "VACATION", "OFFLINE"}


class ApiError(Exception):
    def __init__(self, status, code, message):
        self.status, self.code, self.message = status, code, message


class DirectoryStore:
    def __init__(self, original):
        self.original = original

    @staticmethod
    def initialize(db, fixture):
        # These table names are retained so existing installations keep their cards and save receipts.
        db.executescript("""
            CREATE TABLE IF NOT EXISTS directory_state (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                revision INTEGER NOT NULL,
                fixture INTEGER NOT NULL,
                fixture_version INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS employee_cards (
                id TEXT PRIMARY KEY, payload TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS employee_operations (
                user_id TEXT NOT NULL, operation TEXT NOT NULL,
                fingerprint TEXT NOT NULL, response TEXT NOT NULL,
                PRIMARY KEY (user_id, operation)
            );
        """)
        db.execute("INSERT OR IGNORE INTO directory_state VALUES (1,?,?,?)", (fixture, fixture, fixture))
        db.execute("""
            UPDATE directory_state
            SET revision=revision+1, fixture=?, fixture_version=revision+1
            WHERE id=1 AND fixture<?
        """, (fixture, fixture))

    def snapshot(self, db):
        revision, fixture, fixture_version = db.execute(
            "SELECT revision, fixture, fixture_version FROM directory_state WHERE id=1"
        ).fetchone()
        edited = {id: json.loads(payload) for id, payload in db.execute("SELECT id, payload FROM employee_cards")}
        return Catalog(revision, self.original, fixture_version if fixture >= 2 else 0, edited)

    def save(self, db, account, payload, id=None, *, employee=True):
        if "EDITOR" not in account["roles"]:
            raise ApiError(403, "ACCESS_DENIED", "Изменять карточки может специалист по контенту")
        code = "INVALID_EMPLOYEE" if employee else "INVALID_CARD"
        fields = employee_fields(payload) if employee else None
        try:
            operation = str(UUID(payload["key"]))
        except (ValueError, KeyError, TypeError, AttributeError):
            raise ApiError(422, code, "Не удалось определить ключ сохранения") from None
        expected = payload.get("expectedVersion")
        if id is not None and (type(expected) is not int or expected < 1):
            raise ApiError(422, code, "Откройте актуальную версию карточки")
        change = fields if employee else {"card": {key: value for key, value in payload.items() if key != "key"}}
        fingerprint = hashlib.sha256(serialize([id, expected, change]).encode()).hexdigest()

        db.execute("BEGIN IMMEDIATE")
        receipt = db.execute("""
            SELECT fingerprint, response FROM employee_operations WHERE user_id=? AND operation=?
        """, (account["userId"], operation)).fetchone()
        if receipt:
            if receipt[0] != fingerprint:
                raise ApiError(409, "OPERATION_CONFLICT", "Ключ сохранения уже использован для другой правки")
            return json.loads(receipt[1])

        catalog = self.snapshot(db)
        if employee:
            require_reference(catalog, account, fields["departmentId"], "DEPARTMENT", code,
                              "Выберите подразделение из справочника", optional=False)
        if id is not None:
            current = catalog.get(id, account)
            if not current or not (
                current["kind"] == "EMPLOYEE" if employee else is_editable_reference(current)
            ):
                raise ApiError(404, "OBJECT_UNAVAILABLE", "Карточка недоступна для редактирования")
            if current["version"] != expected:
                raise ApiError(409, "OBJECT_CHANGED", "Карточку уже изменили. Загрузите актуальную версию")
            if not employee:
                fields = reference_fields(payload, current, catalog, account)
        else:
            id = f"e-{uuid4()}"
            current = entry(id, "EMPLOYEE", fields["title"], fields["summary"], active=True)

        revision = catalog.revision + 1
        updated = current | fields | {"version": revision, "updatedAt": int(time.time())}
        response = serialize(updated)
        db.execute("""
            INSERT INTO employee_cards VALUES (?,?)
            ON CONFLICT(id) DO UPDATE SET payload=excluded.payload
        """, (id, response))
        db.execute("UPDATE directory_state SET revision=? WHERE id=1", (revision,))
        db.execute("INSERT INTO employee_operations VALUES (?,?,?,?)", (
            account["userId"], operation, fingerprint, response
        ))
        return updated


def employee_fields(payload):
    fields = text_fields(payload, "INVALID_EMPLOYEE", (
        ("title", "ФИО", 120, True), ("summary", "Должность", 120, True),
        ("departmentId", "Подразделение", 100, True), ("phone", "Телефон", 40, False),
        ("email", "Электронная почта", 120, False), ("location", "Рабочая локация", 160, False),
        ("workStatus", "Статус", 20, True),
    ))
    validate_contacts(fields, "INVALID_EMPLOYEE")
    if fields["workStatus"] not in WORK_STATUSES:
        raise ApiError(422, "INVALID_EMPLOYEE", "Выберите статус сотрудника")
    return fields


def is_editable_reference(item):
    return item["kind"] in {"DEPARTMENT", "LOCATION"} or (
        item["kind"] == "MATERIAL" and item["category"] == "Сервисы"
    )


def reference_fields(payload, item, catalog, account):
    kind = item["kind"]
    fields = text_fields(payload, "INVALID_CARD", (
        ("title", "Название", 120, True), ("summary", "Краткое описание", 250, False),
        ("phone", "Телефон", 40, False), ("email", "Электронная почта", 120, False),
        ("body", "Описание", 3000, False),
    ) + {
        "DEPARTMENT": (
            ("location", "Рабочая локация", 160, False),
            ("parentId", "Вышестоящее подразделение", 100, False),
            ("leaderId", "Руководитель", 100, False),
        ),
        "LOCATION": (
            ("location", "Адрес", 160, True), ("hours", "Часы работы", 120, False),
            ("leaderId", "Контактное лицо", 100, False),
        ),
        "MATERIAL": (
            ("departmentId", "Ответственное подразделение", 100, False),
            ("link", "Ссылка на сервис", 500, False),
        ),
    }[kind])
    validate_contacts(fields, "INVALID_CARD")
    if kind == "DEPARTMENT":
        parent_id = fields["parentId"]
        visited = {item["id"]}
        while parent_id:
            if parent_id in visited:
                raise ApiError(422, "INVALID_CARD", "Вышестоящее подразделение создаёт цикл в структуре")
            visited.add(parent_id)
            parent_id = require_reference(catalog, account, parent_id, "DEPARTMENT", "INVALID_CARD",
                                          "Выберите вышестоящее подразделение из справочника")["parentId"]
    if "leaderId" in fields:
        require_reference(catalog, account, fields["leaderId"], "EMPLOYEE", "INVALID_CARD",
                          "Выберите сотрудника из справочника")
    if kind == "MATERIAL":
        require_reference(catalog, account, fields["departmentId"], "DEPARTMENT", "INVALID_CARD",
                          "Выберите ответственное подразделение из справочника")
        link = fields["link"]
        if link:
            try:
                address = urlsplit(link)
                valid = (address.scheme == "https" and bool(address.hostname) and address.username is None
                         and address.password is None and address.port != 0 and not any(c.isspace() for c in link)
                         and "\\" not in link)
            except ValueError:
                valid = False
            if not valid:
                raise ApiError(422, "INVALID_CARD", "Укажите корректную ссылку HTTPS")
            fields["link"] = address.geturl()
    return fields


def require_reference(catalog, account, id, kind, code, message, *, optional=True):
    if optional and not id:
        return None
    item = catalog.get(id, account)
    if not item or item["kind"] != kind:
        raise ApiError(422, code, message)
    return item


def text_fields(payload, code, definition):
    result = {}
    for key, label, limit, required in definition:
        value = payload.get(key)
        if isinstance(value, str) and key == "body":
            value = value.replace("\r\n", "\n").replace("\r", "\n")
        allowed_controls = "\n\t" if key == "body" else ""
        if not isinstance(value, str) or any(ord(char) < 32 and char not in allowed_controls for char in value):
            raise ApiError(422, code, f"Проверьте поле «{label}»")
        value = value.strip()
        if (required and not value) or len(value) > limit:
            raise ApiError(422, code, f"Проверьте поле «{label}»")
        result[key] = value
    return result


def validate_contacts(fields, code):
    phone, email = fields["phone"], fields["email"]
    if phone and (not re.fullmatch(r"\+?[0-9() .-]+", phone) or not 3 <= sum(c.isdigit() for c in phone) <= 20):
        raise ApiError(422, code, "Проверьте номер телефона")
    if email and not re.fullmatch(r"[^@\s]+@[^@\s.]+(?:\.[^@\s.]+)+", email):
        raise ApiError(422, code, "Проверьте адрес электронной почты")


def serialize(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
