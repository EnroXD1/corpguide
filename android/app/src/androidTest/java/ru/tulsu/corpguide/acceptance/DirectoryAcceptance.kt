package ru.tulsu.corpguide.acceptance

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import ru.tulsu.corpguide.CorpGuideApp
import ru.tulsu.corpguide.domain.Kind
import ru.tulsu.corpguide.domain.SearchQuery
import ru.tulsu.corpguide.integration.ApiFailure
import kotlin.math.ceil

class DirectoryAcceptance : Instrumentation() {
    private lateinit var options: Bundle

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        options = arguments ?: Bundle()
    }

    override fun callApplicationOnCreate(app: Application) {
        super.callApplicationOnCreate(app)
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            val services = (targetContext.applicationContext as CorpGuideApp).services
            runBlocking(Dispatchers.IO) {
                services.auth.restore()
                val mode = options.getString("mode")
                if (mode == "invalid" || mode == "delta") {
                    val session = checkNotNull(services.auth.session.value)
                    val previousSuccess = options.getString("previousSuccess", "0").toLong()
                    val update = runCatching { services.synchronize(session) }
                    val state = services.directory.state(session)
                    SQLiteDatabase.openDatabase(targetContext.getDatabasePath("corpguide.db").path,
                        null, SQLiteDatabase.OPEN_READONLY).use { database ->
                        database.rawQuery("SELECT count(*) FROM directory WHERE scope=? AND id='m-room'",
                            arrayOf(session.scope.key)).use { cursor ->
                            check(cursor.moveToFirst())
                            val rooms = cursor.getInt(0)
                            result.putInt("room_entry_count", rooms)
                            if (mode == "invalid") {
                                val failure = update.exceptionOrNull()
                                check(failure is ApiFailure && failure.code == "INVALID_BATCH")
                                check(state.version == 1L && state.lastSuccess == previousSuccess && rooms == 1)
                            } else {
                                update.getOrThrow()
                                check(state.version == 2L && state.lastSuccess > previousSuccess && rooms == 0)
                                check(services.directory.open(session, "e-orlov", false).item.location.contains("203"))
                            }
                        }
                    }
                    result.putLong("version", state.version)
                    result.putLong("last_success_epoch", state.lastSuccess)
                } else if (mode == "offline") {
                    val session = checkNotNull(services.auth.session.value) { "Sign in and preload the catalog first" }
                    check(!services.auth.connected()) { "Disable Wi-Fi and mobile data before the offline run" }
                    val timings = List(12) {
                        val start = SystemClock.elapsedRealtime()
                        val view = services.directory.open(session, "e-load-00001", recordHistory = false)
                        val elapsed = SystemClock.elapsedRealtime() - start
                        check(view.offline && view.cacheAt > 0 && view.item.id == "e-load-00001")
                        elapsed
                    }
                    val lookup = services.directory.search(session, SearchQuery("00001", Kind.EMPLOYEE))
                    check(lookup.offline && lookup.entries.any { it.id == "e-load-00001" })
                    val networkOnly = runCatching { services.directory.open(session, "m-remote", false) }.exceptionOrNull()
                    check(networkOnly is ApiFailure && networkOnly.code == "OFFLINE_UNAVAILABLE")
                    result.putLong("offline_max_ms", timings.max())
                    check(timings.max() <= 1_000)
                } else {
                    val address = options.getString("address", "https://127.0.0.1:8444")
                    if (services.auth.session.value != null) services.auth.logout()
                    if (services.auth.settings.connection().url != address) services.auth.changeAddress(address)
                    services.auth.login("employee", options.getString("password", "CorpGuideDemo!"))
                    val session = checkNotNull(services.auth.session.value)
                    services.synchronize(session)
                    val state = services.directory.state(session)
                    check(state.lastSuccess > 0)
                    result.putLong("last_success_epoch", state.lastSuccess)
                    SQLiteDatabase.openDatabase(targetContext.getDatabasePath("corpguide.db").path,
                        null, SQLiteDatabase.OPEN_READONLY).use { database ->
                        for ((kind, minimum) in listOf(Kind.EMPLOYEE to 10_000, Kind.MATERIAL to 5_000)) {
                            database.rawQuery("SELECT count(*) FROM directory WHERE scope=? AND kind=?",
                                arrayOf(session.scope.key, kind.name)).use { cursor ->
                                check(cursor.moveToFirst())
                                val count = cursor.getInt(0)
                                result.putInt(kind.name.lowercase() + "_cached", count)
                                check(count >= minimum) { "Expected at least $minimum $kind entries, found $count" }
                            }
                        }
                    }
                    val durations = (1..24).map { index ->
                        val id = index.toString().padStart(5, '0')
                        val isEmployee = index % 2 == 0
                        val kind = if (isEmployee) Kind.EMPLOYEE else Kind.MATERIAL
                        val prefix = if (isEmployee) "e" else "m"
                        val start = SystemClock.elapsedRealtime()
                        val search = services.directory.search(session, SearchQuery(id, kind))
                        val elapsed = SystemClock.elapsedRealtime() - start
                        check(!search.offline && search.entries.any { it.id == "$prefix-load-$id" })
                        elapsed
                    }.sorted()
                    val p95 = durations[ceil(durations.size * 0.95).toInt() - 1]
                    result.putLong("search_repository_p95_ms", p95)
                    result.putInt("online_queries", durations.size)
                    check(p95 <= 2_000)
                }
            }
            result.putString("result", "PASS")
            finish(Activity.RESULT_OK, result)
        } catch (problem: Exception) {
            result.putString("result", "FAIL")
            result.putString("reason", problem.message)
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
