from dataclasses import dataclass, field
import re
import unicodedata

PUBLISHED = 1764547200


def normalize(text):
    return unicodedata.normalize("NFC", text).lower().replace("ё", "е")


def words(text):
    return re.findall(r"[^\W_]+", normalize(text))


def entry(id, kind, title, summary, **fields):
    result = dict.fromkeys(
        ("departmentId", "parentId", "phone", "email", "location", "hours",
         "leaderId", "body", "category", "link"), ""
    )
    return result | dict(
        id=id, kind=kind, title=title, summary=summary, version=1,
        updatedAt=PUBLISHED, cacheable=True
    ) | fields


def employee(id, name, job, dept, ext, mail, location, active=True):
    return entry(id, "EMPLOYEE", name, job, departmentId=dept,
                 phone=f"+7 (4872) 00-{ext[:2]}-{ext[2:]}",
                 email=f"{mail}@sever.example", location=location, active=active, workStatus="UNSPECIFIED")


def material(id, title, category, summary, body, **fields):
    return entry(id, "MATERIAL", title, summary, category=category, body=body, **fields)


def dataset(large):
    records = [
        entry("d-company", "DEPARTMENT", "Компания «Север»", "Управление и координация подразделений",
              phone="+7 (4872) 00-10-00", email="office@sever.example", location="Главный офис",
              body="Общие вопросы адресуйте в приёмную. Единый справочник ведёт команда внутренних коммуникаций."),
        entry("d-it", "DEPARTMENT", "ИТ и сервисы", "Поддержка рабочих систем и оборудования",
              parentId="d-company", phone="+7 (4872) 00-12-00", email="it@sever.example",
              leaderId="e-kuznetsova", location="Главный офис, кабинет 214",
              body="Принимаем заявки на доступ, обслуживаем технику и помогаем с корпоративными сервисами."),
        entry("d-hr", "DEPARTMENT", "Люди и культура", "Адаптация, обучение и кадровые вопросы",
              parentId="d-company", phone="+7 (4872) 00-13-00", email="people@sever.example",
              leaderId="e-volkova", location="Главный офис, кабинет 108"),
        entry("d-ops", "DEPARTMENT", "Операционный отдел", "Работа офиса, пропуска и переговорные",
              parentId="d-company", phone="+7 (4872) 00-14-00", email="office@sever.example",
              leaderId="e-sokolov", location="Главный офис, кабинет 103"),
        employee("e-kuznetsova", "Анна Кузнецова", "Руководитель ИТ и сервисов", "d-it", "1201", "a.kuznetsova", "Главный офис, кабинет 214"),
        employee("e-orlov", "Илья Орлов", "Инженер технической поддержки", "d-it", "1202", "i.orlov", "Главный офис, кабинет 215"),
        employee("e-andreeva", "Мария Андреева", "Аналитик внутренних сервисов", "d-it", "1203",
                 "m.andreeva", "Главный офис, кабинет 215", active=False),
        employee("e-volkova", "Елена Волкова", "Руководитель команды адаптации", "d-hr", "1301", "e.volkova", "Главный офис, кабинет 108"),
        employee("e-smirnova", "Софья Смирнова", "Специалист по контенту", "d-hr", "1302", "s.smirnova", "Главный офис, кабинет 109"),
        employee("e-sokolov", "Михаил Соколов", "Руководитель операционного отдела", "d-ops", "1401", "m.sokolov", "Главный офис, кабинет 103"),
        entry("l-office", "LOCATION", "Главный офис", "Администрация, ИТ-служба и команда адаптации",
              location="Тула, учебный адрес: Справочная улица, 4", hours="Пн–пт, 09:00–18:00",
              leaderId="e-sokolov", phone="+7 (4872) 00-10-00", email="office@sever.example",
              body="Стойка регистрации находится у главного входа. Для прохода понадобится пропуск."),
        entry("l-service", "LOCATION", "Сервисный центр", "Склад и выдача рабочей техники",
              location="Тула, учебный адрес: Справочная улица, 8, корпус 2", hours="Пн–пт, 10:00–17:00",
              leaderId="e-orlov", phone="+7 (4872) 00-12-02", email="it@sever.example"),
        material("m-first-day", "Первый рабочий день", "Памятки",
                 "Пропуск, рабочее место и первые шаги в компании.",
                 "Получите временный пропуск на стойке регистрации. Возьмите документ, удостоверяющий личность.\n\n"
                 "Согласуйте время встречи с руководителем. За рабочей техникой обратитесь в ИТ-службу.\n\n"
                 "После входа в свою учётную запись проверьте почту и контакты своего подразделения.",
                 departmentId="d-hr", phone="+7 (4872) 00-13-00", email="people@sever.example"),
        material("m-wifi", "Подключение к рабочему Wi-Fi", "Инструкции",
                 "Как выбрать рабочую сеть и обратиться за помощью.",
                 "На корпоративном устройстве откройте настройки Wi-Fi и выберите сеть SEVER-STAFF. "
                 "Используйте выданную вам учётную запись. Подключение гостевых устройств согласуйте с ИТ-службой.\n\n"
                 "Если подключение не удаётся, сообщите в поддержку модель устройства и точный текст ошибки.",
                 departmentId="d-it", phone="+7 (4872) 00-12-00", email="it@sever.example"),
        material("m-visitors", "Пропуск для посетителя", "Регламенты",
                 "Время подачи заявки и порядок встречи гостей.",
                 "Сообщите стойке регистрации имя гостя, организацию и время визита за один рабочий день. "
                 "Встречающий сотрудник сопровождает гостя в офисе.", departmentId="d-ops"),
        material("m-helpdesk", "Служба поддержки", "Сервисы",
                 "Запрос доступа, неисправность техники или проблема с учётной записью.",
                 "Укажите тему обращения, время возникновения проблемы и доступный рабочий контакт. "
                 "Для срочного сбоя позвоните в поддержку.", departmentId="d-it",
                 phone="+7 (4872) 00-12-00", email="it@sever.example"),
        material("m-room", "Бронирование переговорной", "Сервисы",
                 "Расписание и правила использования общих переговорных.",
                 "Выберите свободный интервал в календаре переговорной. "
                 "Укажите тему встречи и количество участников.", departmentId="d-ops"),
        material("m-remote", "Порядок удалённой работы", "Документы",
                 "Учебная выдержка из положения о дистанционном формате.",
                 "Согласуйте график с руководителем. Используйте выданное устройство. "
                 "Доступ к внутренним системам предоставляется через корпоративные средства подключения.",
                 departmentId="d-hr", cacheable=False),
        material("m-review", "Проверка публикации материалов", "Инструкции",
                 "Служебная инструкция для команды контента.",
                 "Сверьте заголовок, редакцию и контакты в карточке. Откройте связанные материалы с обычной учётной записью.",
                 departmentId="d-hr", cacheable=False),
    ]
    if large:
        for index in range(1, 9995):
            records.append(employee(f"e-load-{index:05}", f"Тестовый сотрудник {index:05}",
                                    "Инженер учебного стенда", "d-it", f"{index:04}",
                                    f"person{index:05}", "Сервисный центр"))
        for index in range(1, 4996):
            records.append(material(f"m-load-{index:05}", f"Учебная инструкция {index:05}", "Инструкции",
                                    "Проверка справочника на большом наборе данных.",
                                    f"Учебный документ {index:05}. Контакт команды — ИТ и сервисы."))
    return {item["id"]: item for item in records}


@dataclass
class Catalog:
    revision: int
    original: dict
    fixture_change: int = 0
    edited: dict = field(default_factory=dict)

    def __post_init__(self):
        self.items = dict(self.original)
        self.items.update(self.edited)
        if self.fixture_change:
            if "e-orlov" not in self.edited:
                self.items["e-orlov"] = self.items["e-orlov"] | {
                    "location": "Сервисный центр, кабинет 203", "version": self.fixture_change,
                    "updatedAt": PUBLISHED + 86400
                }
            self.items.pop("m-room", None)

    def visible(self, item, account):
        return item["id"] != "m-review" or bool({"EDITOR", "ADMIN"} & set(account["roles"]))

    def get(self, id, account):
        item = self.items.get(id)
        return item if item and self.visible(item, account) else None

    def wire(self, item, expires):
        return item | {"offlineUntil": expires if item["cacheable"] else 0}

    def changes(self, base, account, expires):
        allowed = {key: item for key, item in self.items.items() if self.visible(item, account)}
        full = base == 0 or base > self.revision
        changed = list(allowed.values()) if full else [
            item for item in allowed.values() if item["version"] > base
        ]
        deleted = ["m-room"] if 0 < base < self.fixture_change and not full else []
        return dict(baseVersion=base, version=self.revision, full=full,
                    changed=[self.wire(item, expires) for item in changed if item["cacheable"]],
                    deleted=sorted(deleted), significant=bool(base and (changed or deleted)))

    def search(self, filters, account, expires):
        tokens = words(filters.get("q", ""))[:16]
        result = []
        for item in self.items.values():
            if not self.visible(item, account):
                continue
            if any(filters.get(key) and filters[key] != item[field] for key, field in (
                ("kind", "kind"), ("category", "category"), ("department", "departmentId"), ("parent", "parentId")
            )):
                continue
            if tokens:
                department = self.items.get(item["departmentId"], {}).get("title", "")
                combined = normalize(" ".join(item[field] for field in (
                    "title", "summary", "phone", "email", "location", "body", "category"
                )) + " " + "".join(filter(str.isdigit, item["phone"])) + " " + department)
                if not all(token in combined for token in tokens):
                    continue
            result.append(item)
        category_rank = {"EMPLOYEE": 0, "DEPARTMENT": 1, "MATERIAL": 2, "LOCATION": 3}
        result.sort(key=lambda x: (category_rank[x["kind"]], normalize(x["title"]), x["id"]))
        start = int(filters.get("offset", "0"))
        limit = int(filters.get("limit", "40"))
        return dict(entries=[self.wire(item, expires) for item in result[start:start+limit]],
                    more=len(result) > start + limit)
