package ru.tulsu.corpguide

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.room.Room
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.tulsu.corpguide.application.AuthService
import ru.tulsu.corpguide.data.DirectoryRepo
import ru.tulsu.corpguide.data.FeedbackRepo
import ru.tulsu.corpguide.domain.*
import ru.tulsu.corpguide.integration.ApiFailure
import ru.tulsu.corpguide.storage.LocalDatabase
import ru.tulsu.corpguide.storage.SessionStore
import ru.tulsu.corpguide.storage.SettingsRepo
import ru.tulsu.corpguide.storage.StoredSync
import java.util.concurrent.TimeUnit

class CorpGuideApp : Application() {
    lateinit var services: AppServices
        private set

    override fun onCreate() {
        super.onCreate()
        services = AppServices(this)
        val work = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("corpguide-sync", ExistingPeriodicWorkPolicy.KEEP, work)
    }
}

class AppServices(context: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val database = Room.databaseBuilder(context, LocalDatabase::class.java, "corpguide.db").build()
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val auth = AuthService(SessionStore(context), SettingsRepo(context), connectivity, appScope) { scope ->
        database.withTransaction {
            database.directory().clear(scope.key)
            database.directory().setState(StoredSync(scope.key))
        }
    }
    val directory = DirectoryRepo(database, auth)
    val feedback = FeedbackRepo(database.people(), auth)
    private val connected = MutableStateFlow(auth.connected())
    val online = connected.asStateFlow()
    private val updating = MutableStateFlow(false)
    val syncing = updating.asStateFlow()
    private val syncLock = Mutex()

    init {
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = changeConnection(true)
            override fun onLost(network: Network) = changeConnection(auth.connected())
        })
        appScope.launch {
            auth.restore()
            auth.session.collect { if (it != null && auth.connected()) backgroundSync() }
        }
    }

    private fun changeConnection(active: Boolean) {
        val changed = active != connected.value
        connected.value = active
        if (changed && active) appScope.launch { backgroundSync(force = true) }
    }

    suspend fun synchronize(session: Session, section: Kind? = null, force: Boolean = true) {
        syncLock.withLock {
            if (!force && epochNow() - directory.state(session).lastSuccess < 60) return
            updating.value = true
            try {
                withContext(Dispatchers.IO) { directory.update(session, section) }
            } finally {
                updating.value = false
            }
        }
    }

    suspend fun backgroundSync(force: Boolean = false): Boolean {
        auth.restore()
        val session = auth.session.value ?: return true
        if (!auth.connected()) return false
        return try {
            synchronize(session, force = force)
            true
        } catch (_: ApiFailure) {
            false
        }
    }
}

class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if ((applicationContext as CorpGuideApp).services.backgroundSync()) Result.success() else Result.retry()
}
