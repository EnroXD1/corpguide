package ru.tulsu.corpguide.domain

import java.text.Normalizer
import java.time.Instant
import java.util.Locale

data class UserScope(val userId: String, val serverId: String) {
    val key: String get() = "${serverId.length}:$serverId$userId"
}

enum class Role(val title: String) {
    EMPLOYEE("Сотрудник"), MANAGER("Руководитель"), EDITOR("Специалист по контенту"), ADMIN("Администратор")
}

data class Session(
    val scope: UserScope,
    val name: String,
    val roles: Set<Role>,
    val departmentId: String,
    val expiresAt: Long,
    val token: String,
) {
    fun valid(now: Long = epochNow()) = now < expiresAt
}

data class ConnectionConfig(val url: String, val serverId: String = "")

enum class ThemeMode(val title: String) {
    SYSTEM("Как в системе"), LIGHT("Светлая"), DARK("Тёмная")
}

enum class Kind(val title: String) {
    EMPLOYEE("Сотрудники"), DEPARTMENT("Подразделения"), MATERIAL("Материалы"),
    LOCATION("Локации")
}

const val SERVICES_CATEGORY = "Сервисы"

enum class WorkStatus(val title: String) {
    UNSPECIFIED("Не указан"), WORKING("На работе"), SICK_LEAVE("На больничном"),
    VACATION("В отпуске"), OFFLINE("Не в сети")
}

data class CardDraft(
    val title: String = "",
    val summary: String = "",
    val departmentId: String = "",
    val phone: String = "",
    val email: String = "",
    val location: String = "",
    val workStatus: WorkStatus = WorkStatus.UNSPECIFIED,
    val body: String = "",
    val parentId: String = "",
    val leaderId: String = "",
    val hours: String = "",
    val link: String = "",
) {
    constructor(item: DirectoryObject) : this(
        item.title, item.summary, item.departmentId, item.phone, item.email, item.location, item.workStatus,
        item.body, item.parentId, item.leaderId, item.hours, item.link
    )
}

data class DirectoryObject(
    val id: String,
    val version: Long,
    val kind: Kind,
    val title: String,
    val summary: String,
    val departmentId: String,
    val parentId: String,
    val phone: String,
    val email: String,
    val location: String,
    val hours: String,
    val leaderId: String,
    val body: String,
    val category: String,
    val link: String,
    val updatedAt: Long,
    val offlineUntil: Long,
    val cacheable: Boolean,
    val active: Boolean = true,
    val workStatus: WorkStatus = WorkStatus.UNSPECIFIED,
) {
    val editable: Boolean get() = kind != Kind.MATERIAL || category == SERVICES_CATEGORY

    val searchText: String get() = searchable(
        listOf(title, summary, phone, phone.filter(Char::isDigit), email, location, body, category).joinToString(" ")
    )
}

data class SearchQuery(
    val text: String = "",
    val kind: Kind? = null,
    val category: String = "",
    val department: String = "",
    val parent: String = "",
    val offset: Int = 0,
)

data class SearchPage(val entries: List<DirectoryObject>, val offline: Boolean, val more: Boolean)
data class ObjectView(val item: DirectoryObject, val offline: Boolean, val cacheAt: Long)
data class SyncState(
    val version: Long = 0,
    val lastSuccess: Long = 0,
    val lastAttempt: Long = 0,
    val result: String = "",
    val notice: Long = 0,
    val seenNotice: Long = 0,
)
data class SyncBatch(
    val baseVersion: Long, val version: Long, val full: Boolean, val changed: List<DirectoryObject>,
    val deleted: List<String>, val significant: Boolean,
)

enum class DraftStatus(val title: String) {
    UNSENT("Не отправлено"), SENDING("Отправляется"), UNCONFIRMED("Не подтверждено")
}

data class FeedbackDraft(
    val objectId: String,
    val version: Long,
    val title: String,
    val text: String,
    val key: String = "",
    val status: DraftStatus = DraftStatus.UNSENT,
)

data class FeedbackMessage(
    val id: String, val objectId: String, val objectTitle: String, val author: String,
    val text: String, val createdAt: Long, val status: String,
)

fun epochNow(): Long = Instant.now().epochSecond

fun searchable(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFC)
    .lowercase(Locale.ROOT).replace('ё', 'е')
