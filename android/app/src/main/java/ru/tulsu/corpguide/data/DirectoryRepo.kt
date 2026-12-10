package ru.tulsu.corpguide.data

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import ru.tulsu.corpguide.application.AuthService
import ru.tulsu.corpguide.domain.*
import ru.tulsu.corpguide.integration.*
import ru.tulsu.corpguide.storage.*

class DirectoryRepo(private val db: LocalDatabase, private val auth: AuthService) {
    private val dao = db.directory()
    private val people = db.people()

    fun observe(session: Session) = dao.observeState(session.scope.key).map { it?.publicState() ?: SyncState() }

    suspend fun search(session: Session, query: SearchQuery): SearchPage {
        try {
            return auth.authorized(session) { it.search(session, query) }
        } catch (e: ApiFailure) {
            if (e.code != "NETWORK" && e.status !in 500..599) throw e
        }
        val scope = auth.requireActive(session).scope.key
        val args = mutableListOf<Any>(scope, epochNow())
        val sql = StringBuilder("SELECT * FROM directory WHERE scope=? AND offlineUntil>?")
        listOf("kind" to query.kind?.name.orEmpty(), "category" to query.category,
            "department" to query.department, "parent" to query.parent).forEach { (field, value) ->
            if (value.isNotEmpty()) { sql.append(" AND $field=?"); args.add(value) }
        }
        Regex("[\\p{L}\\p{M}\\p{N}]+").findAll(searchable(query.text)).take(16).forEach {
            sql.append(" AND (instr(searchText, ?) > 0 OR EXISTS (SELECT 1 FROM directory AS dept " +
                "WHERE dept.scope=directory.scope AND dept.id=directory.department AND dept.offlineUntil>? " +
                "AND instr(dept.sortTitle, ?) > 0))")
            args.add(it.value)
            args.add(args[1])
            args.add(it.value)
        }
        sql.append(" ORDER BY CASE kind WHEN 'EMPLOYEE' THEN 0 WHEN 'DEPARTMENT' THEN 1 WHEN 'MATERIAL' THEN 2 ELSE 3 END, sortTitle COLLATE BINARY, id LIMIT 41 OFFSET ?")
        args.add(query.offset)
        val result = dao.search(SimpleSQLiteQuery(sql.toString(), args.toTypedArray()))
        auth.requireActive(session)
        return SearchPage(result.take(40).map(StoredObject::item), true, result.size > 40)
    }

    suspend fun open(session: Session, id: String, recordHistory: Boolean): ObjectView {
        val scope = session.scope.key
        val view = try {
            val remote = auth.authorized(session) { it.open(session, id) }
            if (remote.id != id || remote.version <= 0) throw ApiFailure("INVALID_RESPONSE", "Ответ не соответствует записи")
            if (!remote.cacheable) dao.remove(scope, id)
            ObjectView(remote, false, 0)
        } catch (e: ApiFailure) {
            if (e.status == 403 || e.status == 404) dao.remove(scope, id)
            if (e.code != "NETWORK" && e.status !in 500..599) throw e
            val copy = dao.find(scope, id, epochNow())
                ?: throw ApiFailure("OFFLINE_UNAVAILABLE", "Доступной офлайн-копии нет. Подключитесь к сети")
            ObjectView(copy.item(), true, dao.state(scope)?.lastSuccess ?: 0)
        }
        auth.requireActive(session)
        if (recordHistory) people.addHistory(HistoryEntry(scope, id, epochNow()))
        return view
    }

    suspend fun personal(session: Session, favorites: Boolean): SearchPage {
        val scope = auth.requireActive(session).scope.key
        val ids = if (favorites) people.favorites(scope) else people.history(scope)
        if (ids.isEmpty()) return SearchPage(emptyList(), !auth.connected(), false)
        try {
            val entries = ids.chunked(80).flatMap { idsPage ->
                auth.authorized(session) { it.resolve(session, idsPage) }
            }
            return SearchPage(entries, false, false)
        } catch (e: ApiFailure) {
            if (e.code != "NETWORK" && e.status !in 500..599) throw e
        }
        val entries = ids.mapNotNull { dao.find(scope, it, epochNow())?.item() }
        auth.requireActive(session)
        return SearchPage(entries, true, false)
    }

    suspend fun cardForEdit(session: Session, id: String): DirectoryObject {
        requireEditor(session)
        val item = auth.authorized(session) { it.open(session, id) }
        if (!item.editable || item.id != id) {
            throw ApiFailure("OBJECT_UNAVAILABLE", "Карточка недоступна для редактирования", 404)
        }
        return item
    }

    suspend fun saveCard(session: Session, id: String?, version: Long?, key: String,
                         kind: Kind, draft: CardDraft): DirectoryObject {
        requireEditor(session)
        val item = auth.authorized(session) { it.saveCard(session, id, version, key, kind, draft) }
        if (!item.editable || item.kind != kind || item.id.isBlank() || (id != null && item.id != id) || item.version <= 0) {
            throw ApiFailure("INVALID_RESPONSE", "Сервер не подтвердил сохранение карточки")
        }
        return item
    }

    private fun requireEditor(session: Session) {
        if (Role.EDITOR !in auth.requireActive(session).roles) {
            throw ApiFailure("ACCESS_DENIED", "Изменять карточки может специалист по контенту", 403)
        }
    }

    suspend fun favorite(session: Session, id: String, desired: Boolean) {
        val scope = auth.requireActive(session).scope.key
        if (desired) people.addFavorite(Favorite(scope, id, epochNow())) else people.removeFavorite(scope, id)
    }

    suspend fun isFavorite(session: Session, id: String) = people.hasFavorite(auth.requireActive(session).scope.key, id)

    suspend fun state(session: Session) = dao.state(auth.requireActive(session).scope.key)?.publicState() ?: SyncState()

    suspend fun dismissNotice(session: Session) = dao.dismissNotice(auth.requireActive(session).scope.key)

    suspend fun update(session: Session, section: Kind?) {
        val scope = auth.requireActive(session).scope.key
        val previous = dao.state(scope) ?: StoredSync(scope)
        val attempted = epochNow()
        try {
            val needSnapshot = (dao.earliestExpiry(scope) ?: 0) <= attempted + 30
            val base = if (needSnapshot) 0 else previous.version
            val batch = auth.authorized(session) { it.changes(session, base, section) }
            val now = epochNow()
            val changedIds = batch.changed.map(DirectoryObject::id)
            val uniqueIds = changedIds.toSet()
            if (batch.baseVersion != base || batch.version <= 0 || batch.version < previous.version ||
                (base == 0L && !batch.full) || uniqueIds.size != changedIds.size ||
                batch.deleted.toSet().size != batch.deleted.size || batch.deleted.any { it.isBlank() || it in uniqueIds } ||
                batch.changed.any { !it.cacheable || it.id.isBlank() || it.title.isBlank() ||
                    it.offlineUntil <= now || it.offlineUntil > session.expiresAt ||
                    it.version !in 1..batch.version || (!batch.full && it.version <= base) }) {
                throw ApiFailure("INVALID_BATCH", "Сервер вернул несогласованное обновление")
            }
            val records = batch.changed.map { it.stored(scope) }
            db.withTransaction {
                auth.requireActive(session)
                if (batch.full) dao.clear(scope)
                batch.deleted.forEach { dao.remove(scope, it) }
                dao.upsert(records)
                val latest = dao.state(scope) ?: previous
                dao.setState(latest.copy(version = batch.version, lastSuccess = now, lastAttempt = attempted,
                    result = "Успешно", notice = if (batch.significant && batch.version > previous.version) batch.version else latest.notice))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = if (e is ApiFailure) e.message.orEmpty() else "Не удалось применить обновление"
            // This changes attempt metadata only. The previous transaction remains readable.
            db.withTransaction {
                val latest = dao.state(scope) ?: previous
                dao.setState(latest.copy(lastAttempt = attempted, result = message))
            }
            android.util.Log.w("CorpGuide", "Sync failed: ${(e as? ApiFailure)?.code ?: "LOCAL_FAILURE"}")
            throw ApiFailure((e as? ApiFailure)?.code ?: "LOCAL_FAILURE", message, (e as? ApiFailure)?.status ?: 0)
        }
    }
}

private fun StoredSync.publicState() = SyncState(version, lastSuccess, lastAttempt, result, notice, seenNotice)
private fun StoredObject.item() = JSONObject(payload).toDirectory()
private fun DirectoryObject.stored(scope: String) = StoredObject(scope, id, kind.name, category,
    departmentId, parentId, searchable(title), searchText, offlineUntil, toJson().toString())
