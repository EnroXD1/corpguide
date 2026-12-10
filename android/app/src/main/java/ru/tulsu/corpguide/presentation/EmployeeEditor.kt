package ru.tulsu.corpguide.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.tulsu.corpguide.AppServices
import ru.tulsu.corpguide.domain.*
import ru.tulsu.corpguide.integration.ApiFailure
import java.util.UUID

@Composable
internal fun EmployeeEditor(services: AppServices, session: Session, route: Route.EmployeeEditor,
                            online: Boolean, close: () -> Unit, saved: (DirectoryObject) -> Unit) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var departments by remember { mutableStateOf(emptyList<DirectoryObject>()) }
    var draft by remember { mutableStateOf<EmployeeDraft?>(null) }
    var initial by remember { mutableStateOf<EmployeeDraft?>(null) }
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
            val employee = route.id?.let { services.directory.employeeForEdit(session, it) }
            val results = mutableListOf<DirectoryObject>()
            do {
                val page = services.directory.search(session, SearchQuery(kind = Kind.DEPARTMENT, offset = results.size))
                if (page.offline) throw ApiFailure("NETWORK", "Подключитесь к сети, чтобы открыть редактор")
                results.addAll(page.entries)
            } while (page.more && page.entries.isNotEmpty())
            departments = results
            val form = employee?.let(::EmployeeDraft) ?: EmployeeDraft(departmentId = route.departmentId)
            initial = form
            draft = form
            version = employee?.version
            attemptKey = null
            conflict = false
            uncertain = false
        } catch (e: Exception) {
            error = uiMessage(e)
        } finally { busy = false }
    }

    fun change(value: EmployeeDraft) {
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
                if (conflict || departments.isEmpty()) "Загрузить данные с сервера" else null
            ) { reload++ }
            EmployeeInput("ФИО", form.title, 120, editable) { change(form.copy(title = it)) }
            EmployeeInput("Должность", form.summary, 120, editable) { change(form.copy(summary = it)) }
            EmployeeChoice("Подразделение", departments.firstOrNull { it.id == form.departmentId }?.title.orEmpty(),
                departments.map { it.id to it.title }, editable) { change(form.copy(departmentId = it)) }
            EmployeeInput("Телефон", form.phone, 40, editable, KeyboardType.Phone) { change(form.copy(phone = it)) }
            EmployeeInput("Электронная почта", form.email, 120, editable, KeyboardType.Email) { change(form.copy(email = it)) }
            EmployeeInput("Рабочая локация", form.location, 160, editable) { change(form.copy(location = it)) }
            EmployeeChoice("Статус сотрудника", form.workStatus.title, WorkStatus.entries.map { it.name to it.title },
                editable) { change(form.copy(workStatus = WorkStatus.valueOf(it))) }

            val valid = form.title.isNotBlank() && form.summary.isNotBlank() &&
                departments.any { it.id == form.departmentId }
            Button(modifier = Modifier.fillMaxWidth().heightIn(min = 49.dp),
                enabled = !busy && online && !conflict && valid && (route.id == null || form != initial || uncertain),
                onClick = {
                    focus.clearFocus()
                    busy = true
                    error = ""
                    val key = attemptKey ?: UUID.randomUUID().toString().also { attemptKey = it }
                    scope.launch {
                        try {
                            saved(services.directory.saveEmployee(session, route.id, version, key, form))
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
private fun EmployeeInput(label: String, value: String, limit: Int, enabled: Boolean,
                          keyboard: KeyboardType = KeyboardType.Text, change: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= limit) change(it) }, Modifier.fillMaxWidth(),
        enabled = enabled, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard))
}

@Composable
private fun EmployeeChoice(label: String, value: String, choices: List<Pair<String, String>>,
                           enabled: Boolean, choose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = Subtle)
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
