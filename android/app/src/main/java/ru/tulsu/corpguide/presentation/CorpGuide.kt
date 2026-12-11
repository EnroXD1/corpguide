package ru.tulsu.corpguide.presentation

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.ReportDrawn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ru.tulsu.corpguide.AppServices
import ru.tulsu.corpguide.domain.*
import ru.tulsu.corpguide.integration.ApiFailure

internal sealed interface Route {
    data object Home : Route
    data class Find(val query: SearchQuery = SearchQuery(), val label: String = "") : Route
    data object Favorites : Route
    data object Profile : Route
    data object History : Route
    data object Drafts : Route
    data object Inbox : Route
    data object Admin : Route
    data class Detail(val id: String) : Route
    data class CardEditor(val id: String? = null, val departmentId: String = "") : Route
    data class Report(val value: FeedbackDraft) : Route
    data class Message(val id: String) : Route
}

@Composable
fun CorpGuide(services: AppServices) {
    val session by services.auth.session.collectAsState()
    val ready by services.auth.ready.collectAsState()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val active = session
        when {
            !ready -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { GuideMark() }
            active == null -> Login(services)
            else -> key(active.token) { Workspace(services, active) }
        }
    }
}

@Composable
private fun Login(services: AppServices) {
    var login by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var address by remember { mutableStateOf(services.auth.settings.connection().url) }
    var configuring by remember { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val enabled = login.isNotBlank() && password.isNotBlank() && !loading
    fun submit() {
        if (!enabled) return
        focus.clearFocus()
        loading = true
        error = ""
        coroutine.launch {
            try {
                services.auth.login(login.trim(), password)
                password = ""
            } catch (e: Exception) {
                error = uiMessage(e)
            } finally { loading = false }
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
        .padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(9.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GuideMark()
            Text("CorpGuide", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Surface(color = HeroBackground, shape = CardShape, contentColor = HeroForeground) {
            Box(Modifier.fillMaxWidth()) {
                HeroRings(Modifier.matchParentSize())
                Column(Modifier.padding(21.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("Компания «Север»", color = HeroMuted, style = MaterialTheme.typography.labelLarge)
                    Text("Корпоративный\nсправочник", style = serif.copy(fontSize = 34.sp, lineHeight = 38.sp))
                    Text("Люди, подразделения и рабочие материалы", color = HeroMuted,
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        SectionTitle("Вход в справочник", Modifier.padding(top = 5.dp))
        OutlinedTextField(login, { login = it; error = "" }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Логин") }, leadingIcon = { Icon(Icons.Default.Person, null) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next))
        OutlinedTextField(password, { password = it; error = "" }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Пароль") }, visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { submit() }),
            trailingIcon = { TextButton(onClick = { shown = !shown }) { Text(if (shown) "Скрыть" else "Показать") } })
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { submit() }, enabled = enabled, modifier = Modifier.fillMaxWidth().height(51.dp)) {
            Text(if (loading) "Выполняется вход…" else "Войти", fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = { configuring = true }, enabled = !loading, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Адрес сервера")
        }
    }
    if (configuring) AddressDialog(address, { configuring = false }) {
        address = services.auth.changeAddress(it).url
        error = ""
        configuring = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Workspace(services: AppServices, session: Session) {
    ReportDrawn()
    val routes = remember { mutableStateListOf<Route>(Route.Home) }
    val screenState = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    val route = routes.last()
    val online by services.online.collectAsState()
    val syncBusy by services.syncing.collectAsState()
    val syncFlow = remember(session.scope) { services.directory.observe(session) }
    val sync by syncFlow.collectAsState(initial = SyncState())
    var retry by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    fun open(value: Route) { routes.add(value) }
    fun back() { if (routes.size > 1) routes.removeAt(routes.lastIndex) }
    fun tab(value: Route) {
        routes.clear()
        routes.add(Route.Home)
        if (value != Route.Home) routes.add(value)
    }
    fun refresh() {
        if (syncBusy) return
        scope.launch {
            try {
                services.synchronize(session, (route as? Route.Find)?.query?.kind)
                retry++
                snackbar.showSnackbar("Справочник обновлён")
            } catch (e: Exception) { snackbar.showSnackbar(uiMessage(e)) }
        }
    }
    fun say(message: String) { scope.launch { snackbar.showSnackbar(message) } }

    val screenHandlesBack = route is Route.Report || route is Route.CardEditor
    BackHandler(routes.size > 1 && !screenHandlesBack) { back() }
    val topLevel = route in listOf(Route.Home, Route.Favorites, Route.Profile) || route is Route.Find && routes.size == 2
    val colors = MaterialTheme.colorScheme
    Scaffold(containerColor = colors.background, snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background), title = {
                if (route == Route.Home) Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    GuideMark()
                    Text("CorpGuide", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                } else Text(routeTitle(route), fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }, navigationIcon = {
                if (route != Route.Home) IconButton(onClick = {
                    if (screenHandlesBack) backDispatcher?.onBackPressed() else back()
                }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
            }, actions = {
                if (route is Route.Home || route is Route.Find || route is Route.Favorites ||
                    route is Route.Detail || route is Route.Admin) {
                    if (syncBusy) CircularProgressIndicator(Modifier.padding(end = 11.dp).size(22.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = { refresh() }) { Icon(Icons.Default.Refresh, "Обновить данные") }
                }
            })
        }, bottomBar = {
            if (topLevel) NavigationBar(containerColor = colors.surface, tonalElevation = 0.dp) {
                listOf(Triple(Route.Home, Icons.Default.Home, "Главная"), Triple(Route.Find(), Icons.Default.Search, "Поиск"),
                    Triple(Route.Favorites, Icons.Default.Star, "Избранное"), Triple(Route.Profile, Icons.Default.Person, "Профиль"))
                    .forEach { (target, icon, title) ->
                        val selected = if (target is Route.Find) route is Route.Find else target == route
                        NavigationBarItem(selected = selected, onClick = { tab(target) }, icon = { Icon(icon, null) },
                            label = { Text(title, fontSize = 11.sp) },
                            colors = NavigationBarItemDefaults.colors(indicatorColor = colors.primaryContainer,
                                selectedIconColor = colors.onPrimaryContainer, selectedTextColor = colors.onSurface))
                    }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val screenKey = if (route is Route.Report) "feedback:${route.value.objectId}" else route.toString()
            screenState.SaveableStateProvider(screenKey) {
                when (route) {
                    Route.Home -> Home(session, sync, online, services.auth.settings.notices(session.scope.key),
                        { open(it) }, { refresh() }) {
                        scope.launch { services.directory.dismissNotice(session) }
                    }
                    is Route.Find -> DirectorySearch(services, session, route, online, sync, retry,
                        addEmployee = if (Role.EDITOR in session.roles) {
                            { department -> open(Route.CardEditor(departmentId = department)) }
                        } else null) { open(Route.Detail(it)) }
                    Route.Favorites, Route.History -> PersonalList(services, session, route == Route.Favorites,
                        online, sync, retry) { open(Route.Detail(it)) }
                    is Route.Detail -> DetailScreen(services, session, route.id, online, sync, retry,
                        navigate = { open(it) }, message = ::say)
                    is Route.CardEditor -> CardEditor(services, session, route, online, { back() }) { card ->
                        back()
                        if (route.id == null) open(Route.Detail(card.id))
                        retry++
                        say("Карточка сохранена")
                        scope.launch {
                            try { services.synchronize(session, card.kind) }
                            catch (_: ApiFailure) { say("Карточка сохранена на сервере. Локальная копия ожидает синхронизации") }
                        }
                    }
                    is Route.Report -> ReportForm(services, session, route.value, { back() }, ::say)
                    Route.Profile -> Profile(services, session, { open(it) }, ::say)
                    Route.Drafts -> DraftsScreen(services, session) { open(Route.Report(it)) }
                    Route.Inbox -> InboxScreen(services, session, online) { open(Route.Message(it)) }
                    is Route.Message -> MessageScreen(services, session, route.id, online) { open(Route.Detail(it)) }
                    Route.Admin -> AdminScreen(services, session, sync, online, { refresh() })
                }
            }
        }
    }
}

private fun routeTitle(route: Route): String = when (route) {
    Route.Home -> "CorpGuide"
    is Route.Find -> route.label.ifBlank { "Поиск" }
    Route.Favorites -> "Избранное"
    Route.Profile -> "Профиль"
    Route.History -> "История просмотров"
    Route.Drafts -> "Черновики обращений"
    Route.Inbox -> "Входящие сообщения"
    Route.Admin -> "Диагностика"
    is Route.Detail -> "Карточка справочника"
    is Route.CardEditor -> if (route.id == null) "Новый сотрудник" else "Редактирование карточки"
    is Route.Report -> "Сообщить об ошибке"
    is Route.Message -> "Обращение"
}

@Composable
private fun Home(session: Session, sync: SyncState, online: Boolean, notices: Boolean,
                 navigate: (Route) -> Unit, refresh: () -> Unit, dismissNotice: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
        .padding(top = 4.dp, bottom = 17.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        Surface(color = HeroBackground, shape = CardShape, contentColor = HeroForeground) {
            Box(Modifier.fillMaxWidth()) {
                HeroRings(Modifier.matchParentSize())
                Column(Modifier.padding(horizontal = 19.dp, vertical = 17.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Компания «Север»", style = MaterialTheme.typography.labelLarge, color = HeroMuted)
                    Text("Справочник", style = serif)
                    DotLabel(if (online) "Сеть доступна" else "Офлайн-режим", !online, onHero = true)
                }
            }
        }
        Surface(Modifier.fillMaxWidth().clickable { navigate(Route.Find()) }, color = colors.surface, shape = RoundedCornerShape(17.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant)) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Search, null, tint = colors.primary)
                Text("Имя, подразделение или материал", color = colors.onSurfaceVariant)
            }
        }
        if (!online || sync.result.isNotBlank() && sync.result != "Успешно") {
            Notice(if (online) "Не удалось обновить справочник" else "Офлайн-режим",
                if (online) sync.result else "Доступны разрешённые локальные копии", "Повторить обновление", refresh)
        } else if (notices && sync.notice > sync.seenNotice) {
            Notice("Справочник изменился", "Получены новые данные и удаления", "Понятно", dismissNotice)
        }
        SectionTitle("Разделы")
        Kind.entries.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { kind ->
                    Surface(Modifier.weight(1f).clickable { navigate(Route.Find(SearchQuery(kind = kind), kind.title)) },
                        shape = RoundedCornerShape(17.dp), color = colors.surface) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            IconTile(kindIcon(kind), fill = kindColor(kind), size = 34)
                            Text(kind.title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
        }
        if (Role.MANAGER in session.roles && session.departmentId.isNotBlank()) {
            ActionRow("Моё подразделение", "Состав команды и контакты", Icons.Default.AccountBox,
                { navigate(Route.Detail(session.departmentId)) })
        }
        ActionRow("Избранное", "Сохранённые карточки и материалы", Icons.Default.Star, { navigate(Route.Favorites) }, warningSurface())
        Text("Последнее обновление · ${displayDate(sync.lastSuccess)}", style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant)
    }
}

@Composable
internal fun AddressDialog(current: String, onClose: () -> Unit, save: suspend (String) -> Unit) {
    var value by remember { mutableStateOf(current) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!busy) onClose() }, title = { Text("Адрес сервера") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Укажите HTTPS-адрес. CorpGuide проверит сертификат и версию API.")
                OutlinedTextField(value, { value = it; error = "" }, singleLine = true,
                    label = { Text("Адрес API") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = {
            Button(enabled = !busy && value.isNotBlank(), onClick = {
                busy = true
                coroutine.launch {
                    try { save(value) } catch (e: Exception) { error = uiMessage(e) } finally { busy = false }
                }
            }) { Text(if (busy) "Проверка…" else "Проверить и сохранить") }
        }, dismissButton = { TextButton(onClick = onClose, enabled = !busy) { Text("Отмена") } })
}

internal fun uiMessage(e: Exception): String = when (e) {
    is CancellationException -> throw e
    is ApiFailure -> e.message.orEmpty()
    is org.json.JSONException -> "Сервер вернул неполные данные"
    else -> "Не удалось выполнить действие. Повторите попытку"
}
