package ru.tulsu.corpguide.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.tulsu.corpguide.AppServices
import ru.tulsu.corpguide.domain.*
import ru.tulsu.corpguide.integration.ApiFailure
import java.util.UUID

@Composable
internal fun CardEditor(services: AppServices, session: Session, route: Route.CardEditor,
                        online: Boolean, close: () -> Unit, saved: (DirectoryObject) -> Unit) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var kind by remember { mutableStateOf(Kind.EMPLOYEE) }
    var departments by remember { mutableStateOf(emptyList<DirectoryObject>()) }
    var contactTitle by remember { mutableStateOf("") }
    var selectingContact by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<CardDraft?>(null) }
    var initial by remember { mutableStateOf<CardDraft?>(null) }
    var version by remember { mutableStateOf<Long?>(null) }
    var attemptKey by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var uncertain by remember { mutableStateOf(false) }
    var conflict by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    fun leave() {
        if (busy) return
        if (draft != initial || uncertain) leaving = true else close()
    }

    BackHandler { leave() }
    LaunchedEffect(reload) {
        busy = true
        error = ""
        try {
            val card = route.id?.let { services.directory.cardForEdit(session, it) }
            kind = card?.kind ?: Kind.EMPLOYEE
            val results = mutableListOf<DirectoryObject>()
            if (kind != Kind.LOCATION) {
                do {
                    val page = services.directory.search(session, SearchQuery(kind = Kind.DEPARTMENT, offset = results.size))
                    if (page.offline) throw ApiFailure("NETWORK", "Подключитесь к сети, чтобы открыть редактор")
                    results.addAll(page.entries)
                } while (page.more && page.entries.isNotEmpty())
            }
            departments = results
            contactTitle = card?.leaderId?.takeIf(String::isNotBlank)?.let { id ->
                try { services.directory.open(session, id, recordHistory = false).item.title }
                catch (_: ApiFailure) { "" }
            }.orEmpty()
            val form = card?.let(::CardDraft) ?: CardDraft(departmentId = route.departmentId)
            initial = form
            draft = form
            version = card?.version
            attemptKey = null
            conflict = false
            uncertain = false
        } catch (e: Exception) {
            error = uiMessage(e)
        } finally { busy = false }
    }

    fun change(value: CardDraft) {
        draft = value
        attemptKey = null
        if (!conflict) error = ""
    }

    val form = draft
    val editable = !busy && !uncertain
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)) {
        if (form == null) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            else Notice("Редактор недоступен", error, "Повторить") { reload++ }
        } else {
            if (!online) Notice("Офлайн-режим", "Для сохранения подключитесь к сети")
            if (error.isNotBlank()) Notice(
                if (uncertain) "Сохранение не подтверждено" else "Карточка не сохранена", error,
                if (conflict || (kind == Kind.EMPLOYEE && departments.isEmpty())) "Загрузить данные с сервера" else null
            ) { reload++ }
            val employee = kind == Kind.EMPLOYEE
            val departmentOptions = departments.map { it.id to it.title }
            CardInput(if (employee) "ФИО" else "Название", form.title, 120, editable) { change(form.copy(title = it)) }
            CardInput(if (employee) "Должность" else "Краткое описание", form.summary, if (employee) 120 else 250,
                editable) { change(form.copy(summary = it)) }
            if (employee) {
                CardChoice("Подразделение", departments.firstOrNull { it.id == form.departmentId }?.title.orEmpty(),
                    departmentOptions, editable) { change(form.copy(departmentId = it)) }
            }
            CardInput("Телефон", form.phone, 40, editable, KeyboardType.Phone) { change(form.copy(phone = it)) }
            CardInput("Электронная почта", form.email, 120, editable, KeyboardType.Email) { change(form.copy(email = it)) }
            if (kind != Kind.MATERIAL) {
                CardInput(if (kind == Kind.LOCATION) "Адрес" else "Рабочая локация", form.location, 160, editable) {
                    change(form.copy(location = it))
                }
            }
            when (kind) {
                Kind.EMPLOYEE -> CardChoice("Статус сотрудника", form.workStatus.title,
                    WorkStatus.entries.map { it.name to it.title }, editable) {
                    change(form.copy(workStatus = WorkStatus.valueOf(it)))
                }
                Kind.DEPARTMENT -> {
                    CardChoice("Вышестоящее подразделение",
                        departments.firstOrNull { it.id == form.parentId }?.title ?: "Верхний уровень",
                        listOf("" to "Верхний уровень") + departmentOptions.filter { it.first != route.id },
                        editable) { change(form.copy(parentId = it)) }
                }
                Kind.LOCATION -> CardInput("Часы работы", form.hours, 120, editable) { change(form.copy(hours = it)) }
                Kind.MATERIAL -> {
                    CardChoice("Ответственное подразделение",
                        departments.firstOrNull { it.id == form.departmentId }?.title ?: "Не выбрано",
                        listOf("" to "Не выбрано") + departmentOptions, editable) { change(form.copy(departmentId = it)) }
                    CardInput("Ссылка HTTPS", form.link, 500, editable, KeyboardType.Uri) { change(form.copy(link = it)) }
                }
            }
            if (kind == Kind.DEPARTMENT || kind == Kind.LOCATION) {
                val label = if (kind == Kind.DEPARTMENT) "Руководитель" else "Контактное лицо"
                Column(Modifier.fillMaxWidth()) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = { selectingContact = true }, enabled = editable && online,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(contactTitle.ifBlank { "Выбрать сотрудника" })
                    }
                }
                if (selectingContact) ContactPicker(services, session, label, form.leaderId.isNotBlank(),
                    { selectingContact = false }) { contact ->
                    contactTitle = contact?.title.orEmpty()
                    change(form.copy(leaderId = contact?.id.orEmpty()))
                    selectingContact = false
                }
            }
            if (!employee) {
                CardInput("Описание", form.body, 3000, editable, lines = 4) { change(form.copy(body = it)) }
            }

            val valid = form.title.isNotBlank() && when (kind) {
                Kind.EMPLOYEE -> form.summary.isNotBlank() && departments.any { it.id == form.departmentId }
                Kind.LOCATION -> form.location.isNotBlank()
                else -> true
            }
            Button(modifier = Modifier.fillMaxWidth().heightIn(min = 49.dp),
                enabled = !busy && online && !conflict && valid && (route.id == null || form != initial || uncertain),
                onClick = {
                    focus.clearFocus()
                    busy = true
                    error = ""
                    val key = attemptKey ?: UUID.randomUUID().toString().also { attemptKey = it }
                    scope.launch {
                        try {
                            saved(services.directory.saveCard(session, route.id, version, key, kind, form))
                        } catch (e: Exception) {
                            val detail = uiMessage(e)
                            val api = e as? ApiFailure
                            conflict = api?.code == "OBJECT_CHANGED"
                            uncertain = api == null || api.code in setOf("NETWORK", "INVALID_RESPONSE") || api.status >= 500
                            error = if (uncertain) "$detail. Повторите сохранение для подтверждения." else detail
                        } finally { busy = false }
                    }
                }) {
                Text(when {
                    busy -> "Сохраняется…"
                    uncertain -> "Повторить сохранение"
                    route.id == null -> "Создать карточку"
                    else -> "Сохранить изменения"
                })
            }
        }
        TextButton(onClick = ::leave, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Закрыть") }
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Закрыть редактор?") },
        text = { Text(if (uncertain) "Сервер мог принять запись. Проверьте карточку через поиск."
            else "Введённые изменения пропадут.") },
        confirmButton = { TextButton(onClick = close) { Text("Закрыть") } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text("Продолжить") } },
    )
}

@Composable
private fun CardInput(label: String, value: String, limit: Int, enabled: Boolean,
                      keyboard: KeyboardType = KeyboardType.Text, lines: Int = 1, change: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= limit) change(it) }, Modifier.fillMaxWidth(),
        enabled = enabled, label = { Text(label) }, singleLine = lines == 1, minLines = lines, maxLines = lines + 4,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard))
}

@Composable
private fun CardChoice(label: String, value: String, choices: List<Pair<String, String>>,
                       enabled: Boolean, choose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { expanded = true }, enabled = enabled && choices.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(value.ifBlank { "Выбрать" })
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { choose(id); expanded = false })
            }
        }
    }
}

@Composable
private fun ContactPicker(services: AppServices, session: Session, title: String, hasContact: Boolean,
                          close: () -> Unit, choose: (DirectoryObject?) -> Unit) {
    var query by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(emptyList<DirectoryObject>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(query) {
        loading = true
        error = ""
        entries = emptyList()
        try {
            if (query.isNotBlank()) delay(180)
            val page = services.directory.search(session, SearchQuery(kind = Kind.EMPLOYEE, text = query.trim()))
            entries = page.entries
        } catch (e: Exception) {
            error = uiMessage(e)
        } finally { loading = false }
    }
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(query, { query = it.take(120) }, Modifier.fillMaxWidth(),
                label = { Text("Имя или должность") }, singleLine = true)
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            if (!loading && error.isBlank() && entries.isEmpty()) Text("Сотрудники не найдены")
            LazyColumn(Modifier.heightIn(max = 245.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(entries, key = DirectoryObject::id) { employee ->
                    TextButton(onClick = { choose(employee) }, modifier = Modifier.fillMaxWidth()) {
                        Text(employee.title)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Отмена") } },
        dismissButton = {
            if (hasContact) TextButton(onClick = { choose(null) }) { Text("Убрать") }
        })
}
