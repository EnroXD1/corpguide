import hashlib
import json
import re
import time
from uuid import UUID, uuid4

from .catalog import Catalog, entry


WORK_STATUSES = {"UNSPECIFIED", "WORKING", "SICK_LEAVE", "VACATION", "OFFLINE"}


class ApiError(Exception):
    def __init__(self, status, code, message):
        self.status, self.code, self.message = status, code, message


class EmployeeDirectory:
    def __init__(self, original):
        self.original = original

    @staticmethod
    def initialize(db, fixture):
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

    def save(self, db, account, payload, id=None):
        if "EDITOR" not in account["roles"]:
            raise ApiError(403, "ACCESS_DENIED", "Изменять карточки может специалист по контенту")
        fields = employee_fields(payload)
        try:
            operation = str(UUID(payload["key"]))
        except (ValueError, KeyError, TypeError, AttributeError):
            raise ApiError(422, "INVALID_EMPLOYEE", "Не удалось определить ключ сохранения") from None
        expected = payload.get("expectedVersion")
        if id is not None and (type(expected) is not int or expected < 1):
            raise ApiError(422, "INVALID_EMPLOYEE", "Откройте актуальную версию карточки")
        fingerprint = hashlib.sha256(serialize([id, expected, fields]).encode()).hexdigest()

        db.execute("BEGIN IMMEDIATE")
        receipt = db.execute("""
            SELECT fingerprint, response FROM employee_operations WHERE user_id=? AND operation=?
        """, (account["userId"], operation)).fetchone()
        if receipt:
            if receipt[0] != fingerprint:
                raise ApiError(409, "OPERATION_CONFLICT", "Ключ сохранения уже использован для другой правки")
            return json.loads(receipt[1])

        catalog = self.snapshot(db)
        department = catalog.get(fields["departmentId"], account)
        if not department or department["kind"] != "DEPARTMENT":
            raise ApiError(422, "INVALID_EMPLOYEE", "Выберите подразделение из справочника")
        if id is not None:
            current = catalog.get(id, account)
            if not current or current["kind"] != "EMPLOYEE":
                raise ApiError(404, "OBJECT_UNAVAILABLE", "Карточка сотрудника недоступна")
            if current["version"] != expected:
                raise ApiError(409, "OBJECT_CHANGED", "Карточку уже изменили. Загрузите актуальную версию")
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
    result = {}
    for key, label, limit, required in (
        ("title", "ФИО", 120, True), ("summary", "Должность", 120, True),
        ("departmentId", "Подразделение", 100, True), ("phone", "Телефон", 40, False),
        ("email", "Электронная почта", 120, False), ("location", "Рабочая локация", 160, False),
        ("workStatus", "Статус", 20, True),
    ):
        value = payload.get(key)
        if not isinstance(value, str) or any(ord(char) < 32 for char in value):
            raise ApiError(422, "INVALID_EMPLOYEE", f"Проверьте поле «{label}»")
        value = value.strip()
        if (required and not value) or len(value) > limit:
            raise ApiError(422, "INVALID_EMPLOYEE", f"Проверьте поле «{label}»")
        result[key] = value
    phone, email = result["phone"], result["email"]
    if phone and (not re.fullmatch(r"\+?[0-9() .-]+", phone) or not 3 <= sum(c.isdigit() for c in phone) <= 20):
        raise ApiError(422, "INVALID_EMPLOYEE", "Проверьте номер телефона")
    if email and not re.fullmatch(r"[^@\s]+@[^@\s.]+(?:\.[^@\s.]+)+", email):
        raise ApiError(422, "INVALID_EMPLOYEE", "Проверьте адрес электронной почты")
    if result["workStatus"] not in WORK_STATUSES:
        raise ApiError(422, "INVALID_EMPLOYEE", "Выберите статус сотрудника")
    return result


def serialize(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
