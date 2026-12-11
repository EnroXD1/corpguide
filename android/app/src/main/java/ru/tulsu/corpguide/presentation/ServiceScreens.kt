package ru.tulsu.corpguide.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.tulsu.corpguide.AppServices
import ru.tulsu.corpguide.BuildConfig
import ru.tulsu.corpguide.domain.*

@Composable
internal fun Profile(services: AppServices, session: Session, navigate: (Route) -> Unit, message: (String) -> Unit) {
    val settings = services.auth.settings
    val theme by settings.theme.collectAsState()
    var choosingTheme by remember { mutableStateOf(false) }
    var notices by remember { mutableStateOf(services.auth.settings.notices(session.scope.key)) }
    var leave by remember { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Fact(session.roles.filter { it != Role.EMPLOYEE }.ifEmpty { listOf(Role.EMPLOYEE) }
            .joinToString(", ") { it.title }, session.name)
        if (Role.MANAGER in session.roles && session.departmentId.isNotBlank()) {
            ActionRow("Моё подразделение", "Состав команды и контакты", Icons.Default.AccountBox,
                { navigate(Route.Detail(session.departmentId)) })
        }
        ActionRow("История просмотров", "Недавно открытые карточки", Icons.Default.List, { navigate(Route.History) })
        ActionRow("Черновики обращений", "Неотправленные и неподтверждённые сообщения", Icons.Default.Edit, { navigate(Route.Drafts) })
        if (Role.EDITOR in session.roles) ActionRow("Входящие сообщения", "Замечания сотрудников", Icons.Default.Email,
            { navigate(Route.Inbox) })
        if (Role.ADMIN in session.roles) ActionRow("Диагностика", "Версия приложения, соединение и настройки API",
            Icons.Default.Settings, { navigate(Route.Admin) })
        ActionRow("Тема оформления", theme.title, Icons.Default.Settings, { choosingTheme = true })
        Surface(shape = CardShape, color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Уведомления об обновлении справочника", Modifier.weight(1f).padding(end = 8.dp))
                Switch(notices, {
                    notices = it
                    services.auth.settings.setNotices(session.scope.key, it)
                })
            }
        }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { leave = true }) { Text("Выйти из справочника") }
    }
    if (choosingTheme) AlertDialog(
        onDismissRequest = { choosingTheme = false },
        title = { Text("Тема оформления") },
        text = {
            Column(Modifier.selectableGroup()) {
                ThemeMode.entries.forEach { mode ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                        selected = mode == theme, role = SemanticsRole.RadioButton, onClick = {
                            settings.setTheme(mode)
                            choosingTheme = false
                        }), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = mode == theme, onClick = null)
                        Spacer(Modifier.width(10.dp))
                        Text(mode.title)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosingTheme = false }) { Text("Закрыть") } },
    )
    if (leave) AlertDialog(onDismissRequest = { leave = false }, title = { Text("Завершить сессию?") },
        text = { Text("Для доступа к справочнику потребуется повторный вход.") }, confirmButton = {
            Button(onClick = {
                leave = false
                coroutine.launch {
                    try { services.auth.logout() } catch (e: Exception) { message(uiMessage(e)) }
                }
            }) { Text("Выйти") }
        }, dismissButton = { TextButton(onClick = { leave = false }) { Text("Отмена") } })
}

@Composable
internal fun AdminScreen(services: AppServices, session: Session, sync: SyncState, online: Boolean, refresh: () -> Unit) {
    if (Role.ADMIN !in session.roles) {
        EmptyState("Доступ ограничен", "Для диагностики нужна роль администратора")
        return
    }
    var settings by remember { mutableStateOf(false) }
    val config = services.auth.settings.connection()
    var status by remember { mutableStateOf("") }
    LaunchedEffect(online, sync.lastAttempt) {
        status = if (!online) "Сеть недоступна" else try {
            services.auth.verifyRole(session, Role.ADMIN)
            "HTTPS API v1 доступен"
        } catch (e: Exception) { uiMessage(e) }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DotLabel(if (online) "Сеть доступна" else "Офлайн-режим", !online)
        Fact("Версия CorpGuide", BuildConfig.VERSION_NAME)
        Fact("Адрес API", config.url)
        Fact("Состояние соединения", status.ifBlank { "Проверка…" })
        Fact("Идентификатор сервера", config.serverId)
        Fact("Версия локального кэша", if (sync.version > 0) sync.version.toString() else "Кэш не загружен")
        Fact("Последняя успешная синхронизация", displayDate(sync.lastSuccess))
        Fact("Последняя попытка", displayDate(sync.lastAttempt))
        Fact("Результат", sync.result.ifBlank { "Ещё не выполнялась" })
        Button(onClick = { settings = true }, modifier = Modifier.fillMaxWidth()) { Text("Изменить адрес API") }
        OutlinedButton(onClick = refresh, modifier = Modifier.fillMaxWidth()) { Text("Обновить справочник") }
    }
    if (settings) AddressDialog(config.url, { settings = false }) {
        services.auth.changeAddress(it)
        settings = false
    }
}

@Composable
internal fun ReportForm(services: AppServices, session: Session, initial: FeedbackDraft,
                        close: () -> Unit, say: (String) -> Unit) {
    var draft by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val coroutine = rememberCoroutineScope()
    val fixed = draft.status == DraftStatus.UNCONFIRMED
    fun exit() {
        if (busy) return
        if (!fixed && draft.text != initial.text && draft.text.isNotBlank()) leaving = true else close()
    }
    fun save() {
        coroutine.launch {
            try { services.feedback.save(session, draft); say("Черновик сохранён"); close() }
            catch (e: Exception) { error = uiMessage(e) }
        }
    }
    BackHandler { exit() }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Fact("Запись · версия ${draft.version}", draft.title.ifBlank { draft.objectId })
        if (fixed) Notice("Отправка не подтверждена", "Повтор использует тот же текст и ключ обращения")
        OutlinedTextField(draft.text, { draft = draft.copy(text = it.take(1500)); error = "" },
            enabled = !busy, readOnly = fixed, modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp),
            minLines = 4, label = { Text("Что требуется исправить?") },
            supportingText = { Text("${draft.text.length} / 1500") })
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy && draft.text.trim().length >= 3, onClick = {
            busy = true
            error = ""
            coroutine.launch {
                try {
                    val id = services.feedback.send(session, draft)
                    say(if (id == null) "Нет сети. Обращение сохранено как черновик" else "Обращение принято")
                    close()
                } catch (e: Exception) {
                    error = uiMessage(e)
                    val persisted = services.feedback.drafts(session).firstOrNull { it.objectId == draft.objectId }
                    if (persisted != null) draft = persisted.copy(title = draft.title)
                } finally { busy = false }
            }
        }) { Text(if (busy) "Отправляется…" else if (fixed) "Повторить отправку" else "Отправить сообщение") }
        if (!fixed) OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !busy && draft.text.isNotBlank(),
            onClick = { save() }) { Text("Сохранить черновик") }
        TextButton(modifier = Modifier.fillMaxWidth(), onClick = { exit() }, enabled = !busy) { Text("Закрыть") }
    }
    if (leaving) AlertDialog(onDismissRequest = { leaving = false }, title = { Text("Сохранить черновик?") },
        text = { Text("К сообщению можно вернуться из профиля.") },
        confirmButton = { Button(onClick = { leaving = false; save() }) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = close) { Text("Закрыть без сохранения") } })
}

@Composable
internal fun DraftsScreen(services: AppServices, session: Session, open: (FeedbackDraft) -> Unit) {
    var drafts by remember { mutableStateOf(emptyList<FeedbackDraft>()) }
    var error by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            drafts = services.feedback.drafts(session).map { draft ->
                val title = try { services.directory.open(session, draft.objectId, false).item.title }
                catch (e: Exception) { uiMessage(e); "" }
                draft.copy(title = title)
            }
        } catch (e: Exception) { error = uiMessage(e) }
        finally { ready = true }
    }
    LazyColumn(contentPadding = PaddingValues(17.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!ready) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (error.isNotBlank()) item { Notice("Черновики недоступны", error) }
        if (ready && error.isBlank() && drafts.isEmpty()) item {
            EmptyState("Черновиков пока нет", "Сообщить об ошибке можно из карточки справочника", Icons.Default.Edit)
        }
        items(drafts, key = FeedbackDraft::objectId) { draft ->
            ActionRow(draft.title.ifBlank { "Обращение · ${draft.objectId}" }, draft.status.title, Icons.Default.Edit,
                { open(draft) })
        }
    }
}

@Composable
internal fun InboxScreen(services: AppServices, session: Session, online: Boolean, open: (String) -> Unit) {
    var entries by remember { mutableStateOf<List<FeedbackMessage>?>(null) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(online, reload) {
        entries = null
        error = ""
        try { entries = services.feedback.inbox(session) } catch (e: Exception) { error = uiMessage(e) }
    }
    LazyColumn(contentPadding = PaddingValues(17.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (entries == null && error.isBlank()) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (error.isNotBlank()) item { Notice("Входящие недоступны", error, "Проверить снова") { reload++ } }
        if (entries?.isEmpty() == true) item { EmptyState("Сообщений пока нет", "Здесь появятся обращения сотрудников", Icons.Default.Email) }
        items(entries.orEmpty(), key = FeedbackMessage::id) { message ->
            ActionRow(message.objectTitle, "${message.author} · ${message.status}", Icons.Default.Email,
                { open(message.id) })
        }
    }
}

@Composable
internal fun MessageScreen(services: AppServices, session: Session, id: String, online: Boolean, open: (String) -> Unit) {
    var data by remember { mutableStateOf<FeedbackMessage?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(online, id) {
        data = null
        error = ""
        try { data = services.feedback.inbox(session).firstOrNull { it.id == id }; if (data == null) error = "Сообщение недоступно" }
        catch (e: Exception) { error = uiMessage(e) }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        val message = data
        if (error.isNotBlank()) Notice("Обращение недоступно", error)
        else if (message == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            Fact(message.status, message.objectTitle)
            Fact("Автор", message.author)
            Fact("Отправлено", displayDate(message.createdAt))
            Fact("Текст сообщения", message.text)
            Button(onClick = { open(message.objectId) }) { Text("Открыть связанную карточку") }
        }
    }
}
