package ru.tulsu.corpguide.presentation

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.tulsu.corpguide.AppServices
import ru.tulsu.corpguide.domain.*

@Composable
internal fun DirectorySearch(services: AppServices, session: Session, route: Route.Find, online: Boolean,
                             sync: SyncState, retry: Int, addEmployee: ((String) -> Unit)?, open: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(route.query.text) }
    var selected by rememberSaveable { mutableStateOf(route.query.kind?.name.orEmpty()) }
    var category by rememberSaveable { mutableStateOf(route.query.category) }
    var department by rememberSaveable { mutableStateOf(route.query.department) }
    var deptName by rememberSaveable { mutableStateOf("") }
    var filtering by remember { mutableStateOf(false) }
    val kind = selected.takeIf(String::isNotEmpty)?.let(Kind::valueOf)
    val query = route.query.copy(text = text.trim(), kind = kind, category = category, department = department)
    val coroutine = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<DirectoryObject>()) }
    var busy by remember { mutableStateOf(true) }
    var more by remember { mutableStateOf(false) }
    var offline by remember { mutableStateOf(!online) }
    var error by remember { mutableStateOf("") }
    var expiryRefresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(query, online, sync.version, retry, expiryRefresh) {
        busy = true
        entries = emptyList()
        more = false
        error = ""
        if (text.isNotBlank()) delay(190)
        try {
            val result = services.directory.search(session, query)
            entries = result.entries
            more = result.more
            offline = result.offline
        } catch (e: Exception) { error = uiMessage(e) } finally { busy = false }
    }
    ExpireList(offline, entries) { expiryRefresh++ }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        OutlinedTextField(text, { text = it.take(160) }, Modifier.fillMaxWidth(),
            placeholder = { Text("Поиск по справочнику") }, singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (text.isNotBlank()) IconButton(onClick = { text = "" }) { Icon(Icons.Default.Clear, "Очистить поиск") }
            }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            FilterChip(kind == null, { selected = ""; category = ""; department = "" }, { Text("Все") })
            Kind.entries.forEach { type ->
                FilterChip(kind == type, { selected = type.name; category = ""; department = "" }, { Text(type.title) })
            }
        }
        if (kind == Kind.MATERIAL) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            listOf("Памятки", "Регламенты", "Инструкции", "Документы", SERVICES_CATEGORY).forEach { label ->
                FilterChip(category == label, { category = if (category == label) "" else label }, { Text(label) })
            }
        }
        if (kind == Kind.EMPLOYEE && route.query.department.isBlank()) {
            FilterChip(department.isNotBlank(), { filtering = true },
                { Text(if (department.isBlank()) "Подразделение" else deptName) })
        }
        if (kind == Kind.EMPLOYEE && addEmployee != null) {
            OutlinedButton(onClick = { addEmployee(query.department) }, enabled = online && !offline,
                modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(6.dp))
                Text("Добавить сотрудника")
            }
        }
        if (offline || !online) {
            DotLabel("Офлайн · ${displayDate(sync.lastSuccess)}", true)
        }
        if (error.isNotBlank()) Notice("Поиск недоступен", error, "Повторить") { expiryRefresh++ }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!busy && error.isBlank() && entries.isEmpty()) EmptyState("Ничего не найдено",
            if (offline) "Проверьте запрос или подключитесь к сети" else "Измените запрос или уберите фильтр", Icons.Default.Search)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(entries, key = DirectoryObject::id) { item -> EntryRow(item) { open(item.id) } }
            if (more) item {
                OutlinedButton(enabled = !busy, onClick = {
                    busy = true
                    coroutine.launch {
                        try {
                            val result = services.directory.search(session, query.copy(offset = entries.size))
                            if (result.offline != offline) { expiryRefresh++; return@launch }
                            entries = (entries + result.entries).distinctBy(DirectoryObject::id)
                            more = result.more
                        } catch (e: Exception) { error = uiMessage(e) } finally { busy = false }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Показать ещё") }
            }
        }
    }

    if (filtering) {
        var departments by remember { mutableStateOf(emptyList<DirectoryObject>()) }
        var filterError by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            try { departments = services.directory.search(session, SearchQuery(kind = Kind.DEPARTMENT)).entries }
            catch (e: Exception) { filterError = uiMessage(e) }
        }
        AlertDialog(onDismissRequest = { filtering = false }, title = { Text("Подразделение") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (filterError.isNotBlank()) Text(filterError)
                TextButton(onClick = { department = ""; deptName = ""; filtering = false }) { Text("Все подразделения") }
                departments.forEach { item ->
                    TextButton(onClick = { department = item.id; deptName = item.title; filtering = false }) { Text(item.title) }
                }
            }
        }, confirmButton = { TextButton(onClick = { filtering = false }) { Text("Закрыть") } })
    }
}

@Composable
internal fun PersonalList(services: AppServices, session: Session, favorites: Boolean, online: Boolean,
                          sync: SyncState, retry: Int, open: (String) -> Unit) {
    var data by remember { mutableStateOf<SearchPage?>(null) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(online, sync.version, retry, reload) {
        data = null
        error = ""
        try { data = services.directory.personal(session, favorites) } catch (e: Exception) { error = uiMessage(e) }
    }
    val page = data
    ExpireList(page?.offline == true, page?.entries.orEmpty()) { reload++ }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(17.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (page == null && error.isBlank()) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (error.isNotBlank()) item { Notice("Список недоступен", error, "Повторить") { reload++ } }
        if (page?.offline == true) item { DotLabel("Офлайн · ${displayDate(sync.lastSuccess)}", true) }
        if (page?.entries?.isEmpty() == true) item {
            EmptyState(if (favorites) "Нет доступных закладок" else "История пока пуста",
                if (favorites) "Сохраните нужную карточку кнопкой «В избранное»" else "Откройте карточку, чтобы она появилась здесь",
                if (favorites) Icons.Default.Star else Icons.Default.List)
        }
        items(page?.entries.orEmpty(), key = DirectoryObject::id) { item -> EntryRow(item) { open(item.id) } }
    }
}

@Composable
private fun ExpireList(offline: Boolean, entries: List<DirectoryObject>, expire: () -> Unit) {
    if (!offline || entries.isEmpty()) return
    val deadline = entries.minOf(DirectoryObject::offlineUntil)
    LaunchedEffect(deadline) {
        delay((deadline - epochNow()).coerceAtLeast(0) * 1_000 + 5)
        expire()
    }
}

@Composable
private fun EntryRow(item: DirectoryObject, open: () -> Unit) = ActionRow(item.title,
    if (item.kind == Kind.MATERIAL) listOf(item.category, item.summary).filter(String::isNotBlank).joinToString(" · ")
    else if (item.kind == Kind.EMPLOYEE && item.workStatus != WorkStatus.UNSPECIFIED)
        listOf(item.summary, item.workStatus.title).joinToString(" · ")
    else item.summary, kindIcon(item.kind), open, kindColor(item.kind))

@Composable
internal fun DetailScreen(services: AppServices, session: Session, id: String, online: Boolean,
                          sync: SyncState, retry: Int, navigate: (Route) -> Unit, message: (String) -> Unit) {
    var view by remember { mutableStateOf<ObjectView?>(null) }
    var error by remember { mutableStateOf("") }
    var favorite by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val coroutine = rememberCoroutineScope()
    LaunchedEffect(online, sync.version, retry, reload) {
        view = null
        error = ""
        try {
            val opened = services.directory.open(session, id, !seen)
            favorite = services.directory.isFavorite(session, id)
            view = opened
            seen = true
        } catch (e: Exception) { error = uiMessage(e) }
    }
    val item = view?.item
    if (item == null) {
        Column(Modifier.padding(17.dp)) {
            if (error.isBlank()) LinearProgressIndicator(Modifier.fillMaxWidth())
            else Notice("Карточка недоступна", error, "Повторить") { reload++ }
        }
        return
    }
    val isOffline = view?.offline == true
    if (isOffline) ExpireList(true, listOf(item)) { reload++ }

    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    fun dial(scheme: String, value: String, action: String) {
        runCatching { context.startActivity(Intent(action, Uri.parse("$scheme:$value"))) }
            .onFailure { message("Для этого действия нет подходящего приложения") }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 17.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(color = kindColor(item.kind), shape = CardShape, contentColor = colors.onSurface) {
            Column(Modifier.fillMaxWidth().padding(19.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                IconTile(kindIcon(item.kind), fill = colors.surface)
                Text(item.category.ifBlank { item.kind.title }, style = MaterialTheme.typography.labelLarge, color = colors.primary)
                Text(item.title, style = serif.copy(fontSize = 31.sp, lineHeight = 35.sp))
                if (item.summary.isNotBlank()) Text(item.summary, color = colors.onSurfaceVariant)
                if (item.kind == Kind.EMPLOYEE && !item.active) DotLabel("Неактивный сотрудник", warning = true)
                if (item.kind == Kind.EMPLOYEE && item.workStatus != WorkStatus.UNSPECIFIED) {
                    DotLabel(item.workStatus.title, warning = item.workStatus != WorkStatus.WORKING)
                }
            }
        }
        if (isOffline) Notice("Офлайн-копия", "Синхронизация · ${displayDate(view?.cacheAt ?: 0)}")
        if (item.editable && Role.EDITOR in session.roles) {
            OutlinedButton(onClick = { navigate(Route.CardEditor(item.id)) }, enabled = online && !isOffline,
                modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Edit, null)
                Spacer(Modifier.width(6.dp))
                Text("Редактировать карточку")
            }
        }
        if (item.phone.isNotBlank()) ActionRow("Телефон", item.phone, Icons.Default.Phone,
            { dial("tel", item.phone.filter { it.isDigit() || it == '+' }, Intent.ACTION_DIAL) })
        if (item.email.isNotBlank()) ActionRow("Электронная почта", item.email, Icons.Default.Email,
            { dial("mailto", item.email, Intent.ACTION_SENDTO) })
        if (item.location.isNotBlank()) Fact(if (item.kind == Kind.LOCATION) "Адрес" else "Рабочая локация", item.location)
        if (item.hours.isNotBlank()) Fact("Часы работы", item.hours)
        if (item.departmentId.isNotBlank()) Related(services, session, item.departmentId, "Подразделение", navigate)
        if (item.parentId.isNotBlank()) Related(services, session, item.parentId, "Вышестоящее подразделение", navigate)
        if (item.leaderId.isNotBlank()) Related(services, session, item.leaderId,
            if (item.kind == Kind.LOCATION) "Контактное лицо" else "Руководитель", navigate)
        if (item.body.isNotBlank()) Surface(shape = CardShape, color = colors.surface) {
            Text(item.body, Modifier.fillMaxWidth().padding(17.dp), style = MaterialTheme.typography.bodyLarge,
                lineHeight = 25.sp)
        }
        if (item.link.startsWith("https://")) OutlinedButton(onClick = {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.link))) }
                .onFailure { message("Не удалось открыть ссылку") }
        }) { Text(if (item.category == SERVICES_CATEGORY) "Открыть сервис" else "Открыть документ") }
        if (item.kind == Kind.DEPARTMENT) {
            DepartmentContents(services, session, item.id, navigate)
        }
        Fact("Версия ${item.version}", "Публикация · ${displayDate(item.updatedAt)}")
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
            val next = !favorite
            coroutine.launch {
                try { services.directory.favorite(session, item.id, next); favorite = next }
                catch (e: Exception) { message(uiMessage(e)) }
            }
        }) { Icon(if (favorite) Icons.Default.Star else Icons.Default.Add, null); Spacer(Modifier.width(6.dp))
            Text(if (favorite) "Убрать из избранного" else "В избранное") }
        TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
            coroutine.launch {
                try { navigate(Route.Report(services.feedback.draft(session, item))) }
                catch (e: Exception) { message(uiMessage(e)) }
            }
        }) { Text("Сообщить об ошибке") }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun Related(services: AppServices, session: Session, id: String, label: String, navigate: (Route) -> Unit) {
    var title by remember(id) { mutableStateOf("") }
    LaunchedEffect(id) {
        try { title = services.directory.open(session, id, false).item.title }
        catch (e: Exception) { uiMessage(e) }
    }
    if (title.isNotBlank()) ActionRow(label, title, Icons.Default.Info, { navigate(Route.Detail(id)) })
}

@Composable
private fun DepartmentContents(services: AppServices, session: Session, id: String, navigate: (Route) -> Unit) {
    var teams by remember { mutableStateOf(emptyList<DirectoryObject>()) }
    var members by remember { mutableStateOf(emptyList<DirectoryObject>()) }
    var loadError by remember { mutableStateOf("") }
    LaunchedEffect(id) {
        try {
            teams = services.directory.search(session, SearchQuery(kind = Kind.DEPARTMENT, parent = id)).entries
            members = services.directory.search(session, SearchQuery(kind = Kind.EMPLOYEE, department = id)).entries
        } catch (e: Exception) { loadError = uiMessage(e) }
    }
    if (teams.isNotEmpty()) {
        SectionTitle("Подразделения")
        teams.forEach { EntryRow(it) { navigate(Route.Detail(it.id)) } }
    }
    if (members.isNotEmpty()) {
        SectionTitle("Состав подразделения")
        members.take(4).forEach { EntryRow(it) { navigate(Route.Detail(it.id)) } }
        if (members.size > 4) TextButton(onClick = {
            navigate(Route.Find(SearchQuery(kind = Kind.EMPLOYEE, department = id), "Состав подразделения"))
        }) { Text("Весь состав") }
    }
    if (loadError.isNotBlank()) Text(loadError, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Fact(label: String, value: String) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(15.dp), color = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
            Text(value, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
