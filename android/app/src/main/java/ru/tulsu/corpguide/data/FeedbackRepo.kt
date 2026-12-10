package ru.tulsu.corpguide.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.tulsu.corpguide.application.AuthService
import ru.tulsu.corpguide.domain.*
import ru.tulsu.corpguide.integration.ApiFailure
import ru.tulsu.corpguide.storage.StoredDraft
import ru.tulsu.corpguide.storage.UserDataDao
import java.util.UUID

class FeedbackRepo(private val dao: UserDataDao, private val auth: AuthService) {
    private val operations = Mutex()

    suspend fun draft(session: Session, item: DirectoryObject): FeedbackDraft {
        val saved = dao.draft(auth.requireActive(session).scope.key, item.id)
        val draft = saved?.model(item.title) ?: FeedbackDraft(item.id, item.version, item.title, "")
        return if (draft.status == DraftStatus.UNSENT) draft.copy(version = item.version, key = "") else draft
    }

    suspend fun drafts(session: Session) = dao.drafts(auth.requireActive(session).scope.key).map { it.model("") }

    suspend fun save(session: Session, draft: FeedbackDraft) = operations.withLock {
        val scope = auth.requireActive(session).scope.key
        val existing = dao.draft(scope, draft.objectId)
        if (existing != null && existing.status != DraftStatus.UNSENT.name) return@withLock
        dao.saveDraft(draft.copy(status = DraftStatus.UNSENT).stored(scope))
    }

    suspend fun send(session: Session, draft: FeedbackDraft): String? = operations.withLock {
        val scope = auth.requireActive(session).scope.key
        val existing = dao.draft(scope, draft.objectId)?.model(draft.title)
        val value = if (existing != null && existing.status != DraftStatus.UNSENT) existing else
            draft.copy(text = draft.text.trim(), key = UUID.randomUUID().toString())
        if (value.text.length !in 3..1500) throw ApiFailure("INVALID_TEXT", "Введите от 3 до 1500 символов")
        if (!auth.connected()) {
            dao.saveDraft(value.stored(scope))
            return@withLock null
        }
        val sending = value.copy(status = DraftStatus.SENDING)
        dao.saveDraft(sending.stored(scope))
        try {
            val accepted = auth.authorized(session) { it.send(session, sending) }
            dao.removeDraft(scope, value.objectId)
            accepted
        } catch (e: CancellationException) {
            // A persisted SENDING state is recovered as UNCONFIRMED on the next launch.
            throw e
        } catch (e: Exception) {
            val status = when {
                e is ApiFailure && e.status in 400..499 && e.status != 401 && e.code != "OPERATION_CONFLICT" ->
                    DraftStatus.UNSENT
                else -> DraftStatus.UNCONFIRMED
            }
            dao.saveDraft(value.copy(status = status).stored(scope))
            throw e
        }
    }

    suspend fun inbox(session: Session): List<FeedbackMessage> {
        auth.verifyRole(session, Role.EDITOR)
        return auth.authorized(session) { it.inbox(session) }
    }
}

private fun StoredDraft.model(title: String) = FeedbackDraft(objectId, version, title, text, operationKey,
    DraftStatus.valueOf(status).let { if (it == DraftStatus.SENDING) DraftStatus.UNCONFIRMED else it })
private fun FeedbackDraft.stored(scope: String) = StoredDraft(scope, objectId, version, text, key, status.name)
