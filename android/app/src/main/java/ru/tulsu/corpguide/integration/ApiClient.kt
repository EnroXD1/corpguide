package ru.tulsu.corpguide.integration

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ru.tulsu.corpguide.domain.*
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

class ApiFailure(val code: String, message: String, val status: Int = 0) : Exception(message)

class ApiClient(private val config: ConnectionConfig) {
    suspend fun probe(): ConnectionConfig {
        val response = request("meta")
        if (response.optInt("apiVersion") != 1 || response.optString("serverId").isBlank()) {
            throw ApiFailure("INCOMPATIBLE", "Сервер не поддерживает API CorpGuide v1")
        }
        return config.copy(serverId = response.getString("serverId"))
    }

    suspend fun confirmIdentity() {
        if (probe().serverId != config.serverId) {
            throw ApiFailure("SERVER_ID_MISMATCH", "Сервер изменился. Войдите снова")
        }
    }

    suspend fun login(login: String, password: String) = request(
        "login", body = JSONObject().put("login", login).put("password", password)
    ).toSession()

    suspend fun logout(session: Session) { request("logout", session, JSONObject()) }

    suspend fun me(session: Session) = request("me", session).put("token", session.token).toSession()

    suspend fun changes(session: Session, since: Long, section: Kind?): SyncBatch {
        val response = request("sync?since=$since&section=${section?.name.orEmpty()}", session, timeout = 20_000)
        return SyncBatch(response.getLong("baseVersion"), response.getLong("version"), response.getBoolean("full"),
            response.getJSONArray("changed").objects().map(JSONObject::toDirectory),
            response.getJSONArray("deleted").let { values -> List(values.length()) { values.getString(it) } },
            response.getBoolean("significant"))
    }

    suspend fun search(session: Session, query: SearchQuery): SearchPage {
        val parameters = mapOf("q" to query.text, "kind" to query.kind?.name.orEmpty(), "category" to query.category,
            "department" to query.department, "parent" to query.parent, "offset" to query.offset.toString())
        val response = request("search?" + parameters.entries.joinToString("&") { (key, value) ->
            "$key=${encoded(value)}"
        }, session)
        return SearchPage(response.getJSONArray("entries").objects().map(JSONObject::toDirectory), false,
            response.getBoolean("more"))
    }

    suspend fun open(session: Session, id: String) = request("objects/${encoded(id)}", session).toDirectory()

    suspend fun saveCard(session: Session, id: String?, version: Long?, key: String,
                         kind: Kind, draft: CardDraft): DirectoryObject {
        val body = JSONObject().put("key", key).put("title", draft.title.trim()).put("summary", draft.summary.trim())
            .put("phone", draft.phone.trim()).put("email", draft.email.trim())
        if (kind != Kind.EMPLOYEE) body.put("body", draft.body.trim())
        when (kind) {
            Kind.EMPLOYEE -> body.put("departmentId", draft.departmentId)
                .put("location", draft.location.trim()).put("workStatus", draft.workStatus.name)
            Kind.DEPARTMENT -> body.put("location", draft.location.trim())
                .put("parentId", draft.parentId).put("leaderId", draft.leaderId)
            Kind.LOCATION -> body.put("location", draft.location.trim())
                .put("hours", draft.hours.trim()).put("leaderId", draft.leaderId)
            Kind.MATERIAL -> body.put("departmentId", draft.departmentId).put("link", draft.link.trim())
        }
        val resource = if (kind == Kind.EMPLOYEE) "employees" else "objects"
        if (id == null) return request(resource, session, body).toDirectory()
        return request("$resource/${encoded(id)}", session, body.put("expectedVersion", version), method = "PUT").toDirectory()
    }

    suspend fun resolve(session: Session, ids: List<String>) = request("resolve", session,
        JSONObject().put("ids", JSONArray(ids))).getJSONArray("entries").objects().map(JSONObject::toDirectory)

    suspend fun send(session: Session, draft: FeedbackDraft) = request("feedback", session, JSONObject()
        .put("key", draft.key).put("objectId", draft.objectId).put("version", draft.version).put("text", draft.text)
    ).getString("id")

    suspend fun inbox(session: Session) = request("feedback", session).getJSONArray("entries").objects().map {
        FeedbackMessage(it.getString("id"), it.getString("objectId"), it.getString("objectTitle"),
            it.getString("author"), it.getString("text"), it.getLong("createdAt"), it.getString("status"))
    }

    private suspend fun request(path: String, session: Session? = null, body: JSONObject? = null,
                                timeout: Int = 2_500, method: String = "POST"): JSONObject = withContext(Dispatchers.IO) {
        val connection = URI.create("${config.url}/api/v1/$path").toURL().openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 2_000
            connection.readTimeout = timeout
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            if (path != "meta") connection.setRequestProperty("X-CorpGuide-Server", config.serverId)
            session?.let { connection.setRequestProperty("Authorization", "Bearer ${it.token}") }
            if (body != null) {
                val data = body.toString().encodeToByteArray()
                connection.requestMethod = method
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setFixedLengthStreamingMode(data.size)
                connection.outputStream.use { it.write(data) }
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val error = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use {
                    runCatching { JSONObject(it.readText()) }.getOrNull()
                }
                throw ApiFailure(error?.optString("code")?.takeIf(String::isNotBlank) ?: "HTTP_$status",
                    error?.optString("message")?.takeIf(String::isNotBlank) ?: "Ответ API: $status", status)
            }
            val data = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            try { JSONObject(data) } catch (_: org.json.JSONException) {
                throw ApiFailure("INVALID_RESPONSE", "Сервер вернул неполные данные")
            }
        } catch (_: SSLException) {
            throw ApiFailure("TLS", "Не удалось проверить HTTPS-сертификат сервера")
        } catch (_: IOException) {
            throw ApiFailure("NETWORK", "Нет связи с сервером")
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        fun candidate(value: String): ConnectionConfig {
            val uri = runCatching { URI.create(value.trim().trimEnd('/')) }.getOrNull()
            if (uri == null || uri.scheme != "https" || uri.host.isNullOrBlank() ||
                uri.userInfo != null || uri.query != null || uri.fragment != null || !uri.path.isNullOrEmpty() ||
                uri.port == 0 || uri.port > 65535) {
                throw ApiFailure("INVALID_ADDRESS", "Укажите адрес HTTPS, например https://10.0.2.2:8443")
            }
            return ConnectionConfig(uri.toASCIIString())
        }
    }
}

private fun encoded(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

fun JSONObject.toSession(): Session {
    val values = getJSONArray("roles")
    return Session(UserScope(getString("userId"), getString("serverId")), getString("name"),
        List(values.length()) { Role.valueOf(values.getString(it)) }.toSet(),
        getString("departmentId"), getLong("expiresAt"), getString("token"))
}

fun Session.toJson(): JSONObject = JSONObject().put("userId", scope.userId).put("serverId", scope.serverId)
    .put("name", name).put("roles", JSONArray(roles.map { it.name })).put("departmentId", departmentId)
    .put("expiresAt", expiresAt).put("token", token)

fun JSONObject.toDirectory(): DirectoryObject = DirectoryObject(
    getString("id"), getLong("version"), Kind.valueOf(getString("kind")), getString("title"), getString("summary"),
    getString("departmentId"), getString("parentId"), getString("phone"), getString("email"), getString("location"),
    getString("hours"), getString("leaderId"), getString("body"), getString("category"), getString("link"),
    getLong("updatedAt"), getLong("offlineUntil"), getBoolean("cacheable"), optBoolean("active", true),
    WorkStatus.entries.firstOrNull { it.name == optString("workStatus") } ?: WorkStatus.UNSPECIFIED,
)

fun DirectoryObject.toJson(): JSONObject = JSONObject().put("id", id).put("version", version).put("kind", kind.name)
    .put("title", title).put("summary", summary).put("departmentId", departmentId).put("parentId", parentId)
    .put("phone", phone).put("email", email).put("location", location).put("hours", hours).put("leaderId", leaderId)
    .put("body", body).put("category", category).put("link", link).put("updatedAt", updatedAt)
    .put("offlineUntil", offlineUntil).put("cacheable", cacheable).put("active", active)
    .put("workStatus", workStatus.name)
