package ru.tulsu.corpguide.application

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.tulsu.corpguide.domain.*
import ru.tulsu.corpguide.integration.ApiClient
import ru.tulsu.corpguide.integration.ApiFailure
import ru.tulsu.corpguide.storage.SessionStore
import ru.tulsu.corpguide.storage.SettingsRepo

class AuthService(
    private val store: SessionStore,
    val settings: SettingsRepo,
    private val network: ConnectivityManager,
    private val workers: CoroutineScope,
    private val prepareScope: suspend (UserScope) -> Unit,
) {
    private val mutex = Mutex()
    private val current = MutableStateFlow<Session?>(null)
    val session = current.asStateFlow()
    private val stateReady = MutableStateFlow(false)
    val ready = stateReady.asStateFlow()
    private var expiry: Job? = null

    fun connected(): Boolean = network.getNetworkCapabilities(network.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    suspend fun restore() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (stateReady.value) return@withLock
            try {
                val config = settings.connection()
                val saved = store.read()
                if (saved != null && saved.valid() && saved.scope.serverId == config.serverId) {
                    publish(saved)
                } else if (saved != null) {
                    store.clear()
                }
            } finally {
                stateReady.value = true
            }
        }
    }

    suspend fun login(login: String, password: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val config = settings.connection()
            val checked = ApiClient(config).probe()
            if (config.serverId.isNotBlank() && config.serverId != checked.serverId) {
                throw ApiFailure("SERVER_ID_MISMATCH", "Сервер изменился. Проверьте адрес на экране входа")
            }
            val session = ApiClient(checked).login(login, password)
            validate(session, checked)
            prepareScope(session.scope)
            settings.activate(checked)
            store.save(session)
            publish(session)
        }
    }

    suspend fun logout() {
        val previous = withContext(Dispatchers.IO) {
            mutex.withLock {
                val old = current.value
                val config = settings.connection()
                publish(null)
                store.clear()
                old?.let { it to config }
            }
        }
        if (previous != null) revoke(previous.first, previous.second)
    }

    suspend fun invalidate(session: Session) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (current.value?.token == session.token) {
                publish(null)
                store.clear()
            }
        }
    }

    fun requireActive(expected: Session? = current.value): Session {
        val session = current.value
        if (session == null || session.token != expected?.token || !session.valid() ||
            session.scope.serverId != settings.connection().serverId) {
            throw ApiFailure("SESSION_REQUIRED", "Требуется повторный вход", 401)
        }
        return session
    }

    suspend fun <T> authorized(expected: Session, operation: suspend (ApiClient) -> T): T {
        requireActive(expected)
        if (!connected()) throw ApiFailure("NETWORK", "Нет подключения к сети")
        val client = ApiClient(settings.connection())
        try {
            client.confirmIdentity()
            requireActive(expected)
            return operation(client).also { requireActive(expected) }
        } catch (e: ApiFailure) {
            if (e.status == 401 || e.code == "SERVER_ID_MISMATCH") invalidate(expected)
            throw e
        }
    }

    suspend fun verifyRole(session: Session, role: Role) {
        if (role !in requireActive(session).roles) throw ApiFailure("ACCESS_DENIED", "Недостаточно прав", 403)
        val remote = authorized(session) { it.me(session) }
        if (remote.scope != session.scope || remote.roles != session.roles) {
            invalidate(session)
            throw ApiFailure("ROLE_CHANGED", "Права изменились. Войдите снова", 401)
        }
    }

    suspend fun changeAddress(value: String) = withContext(Dispatchers.IO) {
        val old = current.value
        if (old != null) verifyRole(old, Role.ADMIN)
        val checked = ApiClient(ApiClient.candidate(value)).probe()
        val previous = mutex.withLock {
            if (current.value?.token != old?.token) throw ApiFailure("SESSION_CHANGED", "Сессия изменилась")
            val config = settings.connection()
            if (checked == config) return@withLock null
            settings.activate(checked)
            publish(null)
            store.clear()
            old?.let { it to config }
        }
        previous?.let { revoke(it.first, it.second) }
        checked
    }

    private fun validate(session: Session, config: ConnectionConfig) {
        if (!session.valid() || session.scope.serverId != config.serverId ||
            session.scope.userId.isBlank() || session.token.isBlank() || session.roles.isEmpty()) {
            throw ApiFailure("INVALID_SESSION", "Сервер вернул недействительную сессию")
        }
    }

    private fun publish(session: Session?) {
        expiry?.cancel()
        current.value = session
        if (session != null) {
            expiry = workers.launch {
                delay(((session.expiresAt - epochNow()).coerceAtLeast(0) * 1_000))
                workers.launch { invalidate(session) }
            }
        }
    }

    private suspend fun revoke(session: Session, config: ConnectionConfig) {
        if (!connected()) return
        try {
            ApiClient(config).let { client -> client.confirmIdentity(); client.logout(session) }
        } catch (_: ApiFailure) {
            // The local session was already closed.
        }
    }
}
