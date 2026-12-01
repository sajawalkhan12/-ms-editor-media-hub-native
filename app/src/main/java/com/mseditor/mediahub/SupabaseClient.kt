
package com.mseditor.mediahub

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

data class FollowUser(
    val id: String,
    val username: String,
    val displayName: String,
    val avatarPath: String
)

data class MediaItem(
    val id: String,
    val title: String,
    val description: String,
    val promptText: String,
    val mediaType: String,
    val storagePath: String,
    val externalUrl: String,
    val posterPath: String,
    val createdBy: String,
    val createdAt: String,
    val profileUsername: String = "",
    val profileDisplayName: String = "",
    val profileAvatarPath: String = "",
    val visibility: String = "public"
)

object SupabaseClient {

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun refreshSession(context: android.content.Context, callback: (Result<String>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val prefs = context.getSharedPreferences("auth_session", android.content.Context.MODE_PRIVATE)
                val refreshToken = prefs.getString("refresh_token", "").orEmpty()
                require(refreshToken.isNotBlank()) { "Login session expire ho gayi. Dobara login karein." }

                val connection = URL(
                    SupabaseConfig.SUPABASE_URL.trimEnd('/') + "/auth/v1/token?grant_type=refresh_token"
                ).openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 20000
                    connection.readTimeout = 25000
                    connection.doOutput = true
                    connection.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use {
                        it.write(JSONObject().put("refresh_token", refreshToken).toString().toByteArray(Charsets.UTF_8))
                    }
                    val code = connection.responseCode
                    val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) {
                        val error = JSONObject(raw)
                        throw Exception(error.optString("msg").ifBlank { error.optString("message") }
                            .ifBlank { error.optString("error_description") }.ifBlank { "Session refresh HTTP $code" })
                    }
                    val session = JSONObject(raw)
                    val newAccessToken = session.optString("access_token")
                    require(newAccessToken.isNotBlank()) { "Supabase ne naya access token nahi diya." }
                    val newRefreshToken = session.optString("refresh_token").ifBlank { refreshToken }
                    prefs.edit()
                        .putString("access_token", newAccessToken)
                        .putString("refresh_token", newRefreshToken)
                        .apply()
                    newAccessToken
                } finally {
                    connection.disconnect()
                }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun getMediaItems(
        token: String? = null,
        callback: (Result<List<MediaItem>>) -> Unit
    ) {
        executor.execute {

            val result = runCatching {

                val baseUrl = SupabaseConfig.SUPABASE_URL.trim().trimEnd('/')
                val apiKey = SupabaseConfig.SUPABASE_KEY.trim()

                require(baseUrl.startsWith("https://")) {
                    "Supabase URL sahi nahi hai."
                }

                require(apiKey.isNotBlank()) {
                    "Supabase publishable key khali hai."
                }

                val endpoint =
                    "$baseUrl/rest/v1/media_items?select=*&order=created_at.desc"

                val connection =
                    URL(endpoint).openConnection() as HttpURLConnection

                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 30000
                    connection.readTimeout = 30000
                    connection.useCaches = false

                    connection.setRequestProperty("apikey", apiKey)
                    // Publishable API keys are not user JWTs. Send Authorization only for a real signed-in user token.
                    token?.takeIf { it.isNotBlank() }?.let {
                        connection.setRequestProperty("Authorization", "Bearer $it")
                    }
                    connection.setRequestProperty(
                        "Accept",
                        "application/json"
                    )
                    connection.setRequestProperty(
                        "Accept-Profile",
                        "public"
                    )

                    val responseCode = connection.responseCode

                    val response = if (responseCode in 200..299) {
                        connection.inputStream.bufferedReader().use {
                            it.readText()
                        }
                    } else {
                        val errorText =
                            connection.errorStream
                                ?.bufferedReader()
                                ?.use { it.readText() }
                                ?: "No error details returned"

                        throw Exception(
                            "Supabase HTTP $responseCode: $errorText"
                        )
                    }

                    val parsed = parseMediaItems(response)
                    val ownerIds = parsed.map { it.createdBy }.filter { it.isNotBlank() }.distinct()
                    if (ownerIds.isEmpty()) parsed else {
                        val ids = ownerIds.joinToString(",")
                        val profileRows = JSONArray(restRequest("GET", "profiles?select=id,username,display_name,avatar_path&id=in.($ids)"))
                        val profileMap = mutableMapOf<String, JSONObject>()
                        for (index in 0 until profileRows.length()) {
                            val row = profileRows.getJSONObject(index)
                            profileMap[cleanJsonString(row, "id")] = row
                        }
                        parsed.map { item ->
                            val profile = profileMap[item.createdBy]
                            if (profile == null) item else item.copy(
                                profileUsername = cleanJsonString(profile, "username"),
                                profileDisplayName = cleanJsonString(profile, "display_name"),
                                profileAvatarPath = cleanJsonString(profile, "avatar_path")
                            )
                        }
                    }

                } finally {
                    connection.disconnect()
                }
            }

            mainHandler.post {
                callback(result)
            }
        }
    }


    data class MediaComment(val id: String, val name: String, val text: String, val avatarPath: String = "", val userId: String = "")
    data class EngagementSummary(val likes: Int, val likedByMe: Boolean, val comments: List<MediaComment>)

    private fun restRequest(method: String, path: String, body: String? = null): String {
        val base = SupabaseConfig.SUPABASE_URL.trimEnd('/')
        val key = SupabaseConfig.SUPABASE_KEY.trim()
        val connection = URL("$base/rest/v1/$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 20000
            connection.readTimeout = 20000
            connection.setRequestProperty("apikey", key)
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept-Profile", "public")
            connection.setRequestProperty("Content-Profile", "public")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Prefer", "return=minimal")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw Exception("Supabase HTTP $code: $response")
            return response
        } finally {
            connection.disconnect()
        }
    }

    fun getEngagement(mediaId: String, visitorId: String, callback: (Result<EngagementSummary>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val id = URLEncoder.encode(mediaId, "UTF-8")
                val likesJson = restRequest("GET", "media_likes?select=visitor_id&media_id=eq.$id")
                val likes = JSONArray(likesJson)
                var liked = false
                for (i in 0 until likes.length()) {
                    if (likes.getJSONObject(i).optString("visitor_id") == visitorId) liked = true
                }
                val commentsJson = restRequest("GET", "media_comments?select=id,visitor_name,comment_text,user_id&media_id=eq.$id&order=created_at.asc")
                val commentsArray = JSONArray(commentsJson)
                val comments = mutableListOf<MediaComment>()
                for (i in 0 until commentsArray.length()) {
                    val row = commentsArray.getJSONObject(i)
                    comments.add(MediaComment(row.optString("id", ""), row.optString("visitor_name", "Visitor"), row.optString("comment_text", ""), userId = row.optString("user_id", "")))
                }
                val usernames = comments.map { it.name.trim().removePrefix("@") }
                    .filter { it.matches(Regex("[A-Za-z0-9_.]{3,30}")) }.distinct()
                val avatarMap = mutableMapOf<String, String>()
                if (usernames.isNotEmpty()) {
                    val filter = usernames.joinToString(",") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                    val profiles = JSONArray(restRequest("GET", "profiles?select=username,avatar_path&username=in.($filter)"))
                    for (i in 0 until profiles.length()) {
                        val profile = profiles.getJSONObject(i)
                        avatarMap[profile.optString("username")] = profile.optString("avatar_path")
                    }
                }
                val enrichedComments = comments.map { comment ->
                    comment.copy(avatarPath = avatarMap[comment.name.trim().removePrefix("@")].orEmpty())
                }
                EngagementSummary(likes.length(), liked, enrichedComments)
            }
            mainHandler.post { callback(result) }
        }
    }

    fun toggleLike(mediaId: String, visitorId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val id = URLEncoder.encode(mediaId, "UTF-8")
                val who = URLEncoder.encode(visitorId, "UTF-8")
                val path = "media_likes?select=id&media_id=eq.$id&visitor_id=eq.$who"
                val existing = JSONArray(restRequest("GET", path))
                if (existing.length() > 0) {
                    restRequest("DELETE", "media_likes?media_id=eq.$id&visitor_id=eq.$who")
                } else {
                    val body = JSONObject().put("media_id", mediaId).put("visitor_id", visitorId).toString()
                    restRequest("POST", "media_likes", body)
                }
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    private fun adminRequest(session: AdminSession, method: String, path: String, body: String? = null, storage: Boolean = false): String {
        val base = SupabaseConfig.SUPABASE_URL.trimEnd('/')
        val key = SupabaseConfig.SUPABASE_KEY.trim()
        val endpoint = if (storage) "$base/storage/v1/$path" else "$base/rest/v1/$path"
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 25000
            connection.readTimeout = 25000
            connection.setRequestProperty("apikey", key)
            connection.setRequestProperty("Authorization", "Bearer ${session.accessToken}")
            connection.setRequestProperty("Accept", "application/json")
            if (!storage) {
                connection.setRequestProperty("Content-Profile", "public")
                connection.setRequestProperty("Accept-Profile", "public")
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw Exception("Admin request HTTP $code: $response")
            return response
        } finally { connection.disconnect() }
    }

    fun deleteMedia(session: AdminSession, item: MediaItem, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(session.accessToken.isNotBlank()) { "Admin session expire ho gayi. Dobara login karein." }
                val id = URLEncoder.encode(item.id, "UTF-8")
                // Delete the database row first; if RLS rejects it, the media files remain untouched.
                adminRequest(session, "DELETE", "media_items?id=eq.$id")
                val paths = listOf(item.storagePath, item.posterPath)
                    .filter { it.isNotBlank() && !it.startsWith("http://") && !it.startsWith("https://") }
                paths.forEach { rawPath ->
                    val encoded = rawPath.removePrefix("/").split("/").joinToString("/") {
                        URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                    }
                    runCatching { adminRequest(session, "DELETE", "object/media/$encoded", storage = true) }
                }
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun deleteComment(session: AdminSession, commentId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(session.accessToken.isNotBlank()) { "Admin session expire ho gayi. Dobara login karein." }
                require(commentId.isNotBlank()) { "Comment ID nahi mila." }
                val id = URLEncoder.encode(commentId, "UTF-8")
                adminRequest(session, "DELETE", "media_comments?id=eq.$id")
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun deleteOwnComment(token: String, userId: String, commentId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank() && commentId.isNotBlank()) { "Login ya comment ID nahi mili." }
                val id = URLEncoder.encode(commentId, "UTF-8")
                val uid = URLEncoder.encode(userId, "UTF-8")
                val response = profileRequest(token, "DELETE", "media_comments?id=eq.$id&user_id=eq.$uid", prefer = "return=representation")
                require(JSONArray(response).length() > 0) { "Sirf apna comment delete kar sakte hain." }
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun addComment(mediaId: String, visitorName: String, comment: String, token: String, userId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                val body = JSONObject()
                    .put("media_id", mediaId)
                    .put("visitor_name", visitorName.take(60))
                    .put("comment_text", comment.take(1000))
                    .put("user_id", userId)
                    .toString()
                profileRequest(token, "POST", "media_comments", body, prefer = "return=minimal")
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    private fun cleanJsonString(item: JSONObject, key: String): String {
        val value = item.opt(key)
        if (value == null || value == JSONObject.NULL) return ""
        val text = value.toString().trim()
        return if (text.equals("null", ignoreCase = true)) "" else text
    }

    private fun parseMediaItems(
        response: String
    ): List<MediaItem> {

        val jsonArray = JSONArray(response)
        val items = mutableListOf<MediaItem>()

        for (i in 0 until jsonArray.length()) {

            val item = jsonArray.getJSONObject(i)
            val promptText = cleanJsonString(item, "prompt_text")
                .ifBlank {
                    cleanJsonString(item, "prompt")
                }
                .ifBlank {
                    cleanJsonString(item, "prompt_content")
                }
                .ifBlank {
                    cleanJsonString(item, "promptText")
                }

            items.add(
                MediaItem(
                    id = cleanJsonString(item, "id"),
                    title = cleanJsonString(item, "title"),
                    description = cleanJsonString(item, "description"),
                    promptText = promptText,
                    mediaType = cleanJsonString(item, "media_type"),
                    storagePath = cleanJsonString(item, "storage_path"),
                    externalUrl = cleanJsonString(item, "external_url"),
                    posterPath = cleanJsonString(item, "poster_path"),
                    createdBy = cleanJsonString(item, "created_by"),
                    createdAt = cleanJsonString(item, "created_at"),
                    visibility = cleanJsonString(item, "visibility").ifBlank { "public" }
                )
            )
        }

        return items
    }


    data class AdminSession(val accessToken: String, val userId: String)

    fun signInAndCheckAdmin(
        email: String,
        password: String,
        callback: (Result<AdminSession>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                val base = SupabaseConfig.SUPABASE_URL.trim().trimEnd('/')
                val key = SupabaseConfig.SUPABASE_KEY.trim()
                require(email.isNotBlank()) { "Email enter karein." }
                require(password.isNotBlank()) { "Password enter karein." }
                val authConnection = URL("$base/auth/v1/token?grant_type=password")
                    .openConnection() as HttpURLConnection
                val authJson: JSONObject
                try {
                    authConnection.requestMethod = "POST"
                    authConnection.connectTimeout = 20000
                    authConnection.readTimeout = 20000
                    authConnection.doOutput = true
                    authConnection.setRequestProperty("apikey", key)
                    authConnection.setRequestProperty("Content-Type", "application/json")
                    authConnection.setRequestProperty("Accept", "application/json")
                    val body = JSONObject().put("email", email.trim()).put("password", password).toString()
                    authConnection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val code = authConnection.responseCode
                    val stream = if (code in 200..299) authConnection.inputStream else authConnection.errorStream
                    val raw = stream?.bufferedReader()?.use { it.readText() } ?: ""
                    if (code !in 200..299) {
                        throw Exception("Sign-in failed (HTTP $code): " + try {
                            JSONObject(raw).optString("msg").ifBlank { JSONObject(raw).optString("message") }.ifBlank { "Email/password check karein." }
                        } catch (_: Exception) { "Email/password check karein." })
                    }
                    authJson = JSONObject(raw)
                } finally {
                    authConnection.disconnect()
                }

                val token = authJson.optString("access_token")
                val userId = authJson.optJSONObject("user")?.optString("id").orEmpty()
                require(token.isNotBlank() && userId.isNotBlank()) { "Supabase session details nahi mile." }

                val rpc = URL("$base/rest/v1/rpc/is_media_admin").openConnection() as HttpURLConnection
                try {
                    rpc.requestMethod = "POST"
                    rpc.connectTimeout = 20000
                    rpc.readTimeout = 20000
                    rpc.doOutput = true
                    rpc.setRequestProperty("apikey", key)
                    rpc.setRequestProperty("Authorization", "Bearer $token")
                    rpc.setRequestProperty("Content-Type", "application/json")
                    rpc.setRequestProperty("Accept", "application/json")
                    rpc.setRequestProperty("Content-Profile", "public")
                    rpc.setRequestProperty("Accept-Profile", "public")
                    rpc.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
                    val code = rpc.responseCode
                    val stream = if (code in 200..299) rpc.inputStream else rpc.errorStream
                    val raw = stream?.bufferedReader()?.use { it.readText() } ?: ""
                    if (code !in 200..299) throw Exception("Admin permission check failed (HTTP $code): $raw")
                    val allowed = raw.trim().equals("true", true) ||
                        (try { JSONObject(raw).optBoolean("is_media_admin") } catch (_: Exception) { false })
                    if (!allowed) throw Exception("Login ho gaya, lekin is account ko Media Admin permission nahi mili.")
                } finally {
                    rpc.disconnect()
                }
                AdminSession(token, userId)
            }
            mainHandler.post { callback(result) }
        }
    }


    fun uploadMedia(
        context: android.content.Context,
        session: AdminSession,
        mediaUri: android.net.Uri,
        posterUri: android.net.Uri?,
        title: String,
        description: String,
        mediaType: String,
        promptText: String,
        callback: (Result<Unit>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                require(mediaType in listOf("video_songs", "video_tutorial", "video_prompt", "image_prompt", "presets_assets")) { "Category valid nahi hai." }
                val base = SupabaseConfig.SUPABASE_URL.trimEnd('/')
                val key = SupabaseConfig.SUPABASE_KEY.trim()
                fun uploadObject(uri: android.net.Uri, folder: String): String {
                    val resolver = context.contentResolver
                    val mime = resolver.getType(uri) ?: "application/octet-stream"
                    val displayName = try {
                        resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        }
                    } catch (_: Exception) { null } ?: "upload.bin"
                    val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val objectPath = "$folder/${java.util.UUID.randomUUID()}_$safeName"
                    val encoded = objectPath.split("/").joinToString("/") {
                        URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                    }
                    val connection = URL("$base/storage/v1/object/media/$encoded").openConnection() as HttpURLConnection
                    try {
                        connection.requestMethod = "POST"
                        connection.connectTimeout = 30000
                        connection.readTimeout = 180000
                        connection.doOutput = true
                        connection.setChunkedStreamingMode(64 * 1024)
                        connection.setRequestProperty("apikey", key)
                        connection.setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                        connection.setRequestProperty("Content-Type", mime)
                        connection.setRequestProperty("x-upsert", "false")
                        resolver.openInputStream(uri)?.use { input ->
                            connection.outputStream.use { output -> input.copyTo(output, 64 * 1024) }
                        } ?: throw Exception("Selected file read nahi ho saki.")
                        val code = connection.responseCode
                        val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                            ?.bufferedReader()?.use { it.readText() } ?: ""
                        if (code !in 200..299) throw Exception("Storage HTTP $code: $raw")
                    } finally { connection.disconnect() }
                    return objectPath
                }
                val mediaPath = uploadObject(mediaUri, "media")
                val posterPath = if (posterUri != null) uploadObject(posterUri, "posters") else ""
                val body = JSONObject()
                    .put("title", title)
                    .put("description", description)
                    .put("media_type", mediaType)
                    .put("prompt_text", promptText.ifBlank { null })
                    .put("storage_path", mediaPath)
                    .put("external_url", "")
                    .put("poster_path", posterPath)
                    .put("created_by", session.userId)
                    .toString()
                val insert = URL("$base/rest/v1/media_items").openConnection() as HttpURLConnection
                try {
                    insert.requestMethod = "POST"
                    insert.connectTimeout = 30000
                    insert.readTimeout = 30000
                    insert.doOutput = true
                    insert.setRequestProperty("apikey", key)
                    insert.setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                    insert.setRequestProperty("Content-Type", "application/json")
                    insert.setRequestProperty("Content-Profile", "public")
                    insert.setRequestProperty("Prefer", "return=minimal")
                    insert.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val code = insert.responseCode
                    val raw = (if (code in 200..299) insert.inputStream else insert.errorStream)
                        ?.bufferedReader()?.use { it.readText() } ?: ""
                    if (code !in 200..299) throw Exception("Media record HTTP $code: $raw")
                } finally { insert.disconnect() }
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }



    fun getFollowUsers(token: String, userId: String, showFollowers: Boolean, callback: (Result<List<FollowUser>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                val id = URLEncoder.encode(userId, "UTF-8")
                val idColumn = if (showFollowers) "follower_id" else "following_id"
                val rows = JSONArray(profileRequest(token, "GET", "user_follows?select=$idColumn&${if (showFollowers) "following_id" else "follower_id"}=eq.$id"))
                val ids = (0 until rows.length()).mapNotNull { index ->
                    rows.optJSONObject(index)?.optString(idColumn)?.takeIf { it.isNotBlank() }
                }.distinct()
                if (ids.isEmpty()) emptyList()
                else {
                    val inFilter = ids.joinToString(",")
                    val profiles = JSONArray(profileRequest(token, "GET", "profiles?select=id,username,display_name,avatar_path&id=in.($inFilter)"))
                    val byId = (0 until profiles.length()).mapNotNull { index ->
                        profiles.optJSONObject(index)?.let { row ->
                            val profileId = row.optString("id")
                            if (profileId.isBlank()) null else profileId to FollowUser(
                                profileId, row.optString("username"), row.optString("display_name"), row.optString("avatar_path")
                            )
                        }
                    }.toMap()
                    ids.mapNotNull { byId[it] }
                }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun isFollowing(token: String, followerId: String, followingId: String, callback: (Boolean) -> Unit) {
        executor.execute {
            val following = runCatching {
                val follower = URLEncoder.encode(followerId, "UTF-8")
                val target = URLEncoder.encode(followingId, "UTF-8")
                JSONArray(profileRequest(token, "GET", "user_follows?select=following_id&follower_id=eq.$follower&following_id=eq.$target")).length() > 0
            }.getOrDefault(false)
            mainHandler.post { callback(following) }
        }
    }

    fun toggleFollow(token: String, followerId: String, followingId: String, currentlyFollowing: Boolean, callback: (Result<Boolean>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && followerId.isNotBlank() && followingId.isNotBlank())
                require(followerId != followingId) { "Apne aap ko follow nahi kar sakte." }
                val follower = URLEncoder.encode(followerId, "UTF-8")
                val target = URLEncoder.encode(followingId, "UTF-8")
                if (currentlyFollowing) {
                    profileRequest(token, "DELETE", "user_follows?follower_id=eq.$follower&following_id=eq.$target")
                    false
                } else {
                    val body = JSONObject().put("follower_id", followerId).put("following_id", followingId).toString()
                    profileRequest(token, "POST", "user_follows", body)
                    true
                }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun updateUserPost(token: String, userId: String, itemId: String, title: String, description: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank() && itemId.isNotBlank())
                val id = URLEncoder.encode(itemId, "UTF-8")
                val body = JSONObject().put("title", title.take(160)).put("description", description.take(2000)).toString()
                profileRequest(token, "PATCH", "media_items?id=eq.$id&created_by=eq.$userId", body)
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun updateUserPostVisibility(
        token: String,
        userId: String,
        item: MediaItem,
        visibility: String,
        callback: (Result<Unit>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                require(item.id.isNotBlank() && item.createdBy == userId) { "Yeh post aapke account ki nahi hai." }
                require(visibility == "public" || visibility == "private") { "Privacy option sahi nahi hai." }
                if (item.visibility == visibility) {
                    Unit
                } else {
                    val oldPath = item.storagePath
                    var sourceBucket = ""
                    var sourceKey = ""
                    var destinationBucket = ""
                    var destinationKey = ""
                    var newPath = oldPath

                    when {
                        oldPath.startsWith("user-posts/$userId/") && visibility == "private" -> {
                            sourceBucket = "media"
                            sourceKey = oldPath
                            destinationBucket = "private-user-posts"
                            destinationKey = "$userId/${oldPath.removePrefix("user-posts/$userId/")}"
                            newPath = "private-user-posts/$destinationKey"
                        }
                        oldPath.startsWith("private-user-posts/$userId/") && visibility == "public" -> {
                            sourceBucket = "private-user-posts"
                            sourceKey = oldPath.removePrefix("private-user-posts/")
                            destinationBucket = "media"
                            destinationKey = "user-posts/$userId/${oldPath.removePrefix("private-user-posts/$userId/")}"
                            newPath = destinationKey
                        }
                        oldPath.isBlank() && item.externalUrl.isNotBlank() -> {
                            // Linked media cannot be made private at its original host.
                            // The media_items RLS policy hides the record from other app users.
                        }
                        else -> throw Exception("Is post ka storage path publish/private switch ke liye supported nahi hai.")
                    }

                    var moved = false
                    if (sourceBucket.isNotBlank()) {
                        val moveBody = JSONObject()
                            .put("bucketId", sourceBucket)
                            .put("sourceKey", sourceKey)
                            .put("destinationBucket", destinationBucket)
                            .put("destinationKey", destinationKey)
                            .toString()
                        profileRequest(token, "POST", "object/move", moveBody, storage = true)
                        moved = true
                    }

                    try {
                        val id = URLEncoder.encode(item.id, "UTF-8")
                        val updateBody = JSONObject()
                            .put("visibility", visibility)
                            .put("storage_path", newPath)
                            .toString()
                        val updatedRows = JSONArray(
                            profileRequest(
                                token,
                                "PATCH",
                                "media_items?id=eq.$id&created_by=eq.$userId",
                                updateBody,
                                prefer = "return=representation"
                            )
                        )
                        if (updatedRows.length() == 0) {
                            throw Exception("Post update nahi hui. Ownership ya permission check karein.")
                        }
                    } catch (error: Exception) {
                        if (moved) {
                            val rollbackBody = JSONObject()
                                .put("bucketId", destinationBucket)
                                .put("sourceKey", destinationKey)
                                .put("destinationBucket", sourceBucket)
                                .put("destinationKey", sourceKey)
                                .toString()
                            try {
                                profileRequest(token, "POST", "object/move", rollbackBody, storage = true)
                            } catch (rollbackError: Exception) {
                                throw Exception(
                                    "Post privacy update fail hui aur media rollback bhi fail hua: ${rollbackError.message}",
                                    error
                                )
                            }
                        }
                        throw error
                    }
                    Unit
                }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun deleteUserPost(token: String, userId: String, item: MediaItem, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                require(item.id.isNotBlank() && item.createdBy == userId) { "Yeh post aapke account ki nahi hai." }
                val storedPath = item.storagePath
                if (storedPath.startsWith("user-posts/$userId/")) {
                    val storageBody = JSONObject().put("prefixes", JSONArray().put(storedPath)).toString()
                    profileRequest(token, "DELETE", "object/media", storageBody, storage = true)
                } else if (storedPath.startsWith("private-user-posts/$userId/")) {
                    val privateObjectPath = storedPath.removePrefix("private-user-posts/")
                    val storageBody = JSONObject().put("prefixes", JSONArray().put(privateObjectPath)).toString()
                    profileRequest(token, "DELETE", "object/private-user-posts", storageBody, storage = true)
                } else {
                    require(storedPath.isBlank() && item.externalUrl.isNotBlank()) {
                        "Sirf apni user post delete kar sakte hain."
                    }
                }
                val id = URLEncoder.encode(item.id, "UTF-8")
                val deletedRows = JSONArray(
                    profileRequest(token, "DELETE", "media_items?id=eq.$id&created_by=eq.$userId", prefer = "return=representation")
                )
                if (deletedRows.length() == 0) {
                    throw Exception("Post database se delete nahi hui. Login dobara karein ya delete permission check karein.")
                }
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun uploadUserPost(
        context: android.content.Context,
        token: String,
        userId: String,
        mediaUri: android.net.Uri,
        mediaKind: String,
        title: String,
        description: String,
        visibility: String = "public",
        callback: (Result<String>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                require(mediaKind == "image" || mediaKind == "video") { "Image ya video select karein." }
                require(visibility == "public" || visibility == "private") { "Post privacy select karein." }
                val resolver = context.contentResolver
                val mime = resolver.getType(mediaUri) ?: "application/octet-stream"
                require(if (mediaKind == "image") mime.startsWith("image/") else mime.startsWith("video/")) {
                    "Selected file ka type sahi nahi hai."
                }
                val displayName = try {
                    resolver.query(mediaUri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                } catch (_: Exception) { null } ?: if (mediaKind == "image") "image" else "video"
                val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val privatePost = visibility == "private"
                val bucket = if (privatePost) "private-user-posts" else "media"
                val objectPath = if (privatePost) "$userId/${java.util.UUID.randomUUID()}_$safeName"
                    else "user-posts/$userId/${java.util.UUID.randomUUID()}_$safeName"
                val storedPath = if (privatePost) "private-user-posts/$objectPath" else objectPath
                val encoded = objectPath.split("/").joinToString("/") {
                    URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                }
                val base = SupabaseConfig.SUPABASE_URL.trimEnd('/')
                val upload = URL("$base/storage/v1/object/$bucket/$encoded").openConnection() as HttpURLConnection
                try {
                    upload.requestMethod = "POST"
                    upload.connectTimeout = 30000
                    upload.readTimeout = 180000
                    upload.doOutput = true
                    upload.setChunkedStreamingMode(64 * 1024)
                    upload.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
                    upload.setRequestProperty("Authorization", "Bearer $token")
                    upload.setRequestProperty("Content-Type", mime)
                    upload.setRequestProperty("x-upsert", "false")
                    resolver.openInputStream(mediaUri)?.use { input ->
                        upload.outputStream.use { output -> input.copyTo(output, 64 * 1024) }
                    } ?: throw Exception("Selected file read nahi ho saki.")
                    val uploadCode = upload.responseCode
                    val uploadResponse = (if (uploadCode in 200..299) upload.inputStream else upload.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (uploadCode !in 200..299) throw Exception("Storage HTTP $uploadCode: $uploadResponse")
                } finally { upload.disconnect() }

                val body = JSONObject()
                    .put("title", title.take(160))
                    .put("description", description.take(2000))
                    .put("media_type", if (mediaKind == "image") "image" else "movie")
                    .put("storage_path", storedPath)
                    .put("external_url", "")
                    .put("poster_path", "")
                    .put("created_by", userId)
                    .put("visibility", visibility)
                    .toString()
                val insert = URL("$base/rest/v1/media_items").openConnection() as HttpURLConnection
                try {
                    insert.requestMethod = "POST"
                    insert.connectTimeout = 30000
                    insert.readTimeout = 30000
                    insert.doOutput = true
                    insert.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
                    insert.setRequestProperty("Authorization", "Bearer $token")
                    insert.setRequestProperty("Content-Type", "application/json")
                    insert.setRequestProperty("Content-Profile", "public")
                    insert.setRequestProperty("Prefer", "return=representation")
                    insert.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val code = insert.responseCode
                    val response = (if (code in 200..299) insert.inputStream else insert.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw Exception("Post record HTTP $code: $response")
                    val rows = JSONArray(response)
                    require(rows.length() > 0) { "Post save hui lekin ID nahi mili." }
                    rows.getJSONObject(0).optString("id").also { require(it.isNotBlank()) }
                } finally { insert.disconnect() }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun uploadUserPostLink(
        token: String,
        userId: String,
        mediaUrl: String,
        title: String,
        description: String,
        visibility: String,
        callback: (Result<String>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                val cleanUrl = mediaUrl.trim()
                require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) {
                    "Sahi http/https media link paste karein."
                }
                require(visibility == "public" || visibility == "private") { "Post privacy select karein." }
                val body = JSONObject()
                    .put("title", title.take(160))
                    .put("description", description.take(2000))
                    .put("media_type", "video")
                    .put("storage_path", "")
                    .put("external_url", cleanUrl)
                    .put("poster_path", "")
                    .put("created_by", userId)
                    .put("visibility", visibility)
                    .toString()
                val response = profileRequest(token, "POST", "media_items", body, prefer = "return=representation")
                val rows = JSONArray(response)
                require(rows.length() > 0) { "Post save hui lekin ID nahi mili." }
                rows.getJSONObject(0).optString("id").also { require(it.isNotBlank()) }
            }
            mainHandler.post { callback(result) }
        }
    }

    private const val APPEARANCE_SETTINGS_PATH = "appearance/site-settings.json"

    private fun publicAppearanceUrl(path: String): String {
        val encoded = path.split("/").joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        return SupabaseConfig.SUPABASE_URL.trimEnd('/') +
            "/storage/v1/object/public/media/" + encoded
    }

    fun getAppLogo(callback: (Result<String>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val url = URL(publicAppearanceUrl(APPEARANCE_SETTINGS_PATH) + "?v=" + System.currentTimeMillis())
                val connection = url.openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 15000
                    connection.readTimeout = 20000
                    connection.useCaches = false
                    connection.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
                    val code = connection.responseCode
                    if (code == 404) return@runCatching ""
                    if (code !in 200..299) throw Exception("Appearance settings HTTP $code")
                    val raw = connection.inputStream.bufferedReader().use { it.readText() }
                    JSONObject(raw).optString("logo", "")
                } finally {
                    connection.disconnect()
                }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun updateAppLogo(
        context: android.content.Context,
        session: AdminSession,
        imageUri: android.net.Uri,
        callback: (Result<String>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                require(session.accessToken.isNotBlank()) { "Admin session expire ho gayi. Dobara login karein." }
                val base = SupabaseConfig.SUPABASE_URL.trimEnd('/')
                val key = SupabaseConfig.SUPABASE_KEY.trim()
                val settingsUrl = URL(publicAppearanceUrl(APPEARANCE_SETTINGS_PATH) + "?v=" + System.currentTimeMillis())
                val settingsConnection = settingsUrl.openConnection() as HttpURLConnection
                val settings = try {
                    settingsConnection.requestMethod = "GET"
                    settingsConnection.connectTimeout = 15000
                    settingsConnection.readTimeout = 20000
                    settingsConnection.setRequestProperty("apikey", key)
                    val code = settingsConnection.responseCode
                    when {
                        code in 200..299 -> JSONObject(settingsConnection.inputStream.bufferedReader().use { it.readText() })
                        code == 404 -> JSONObject()
                        else -> throw Exception("Existing appearance settings HTTP $code")
                    }
                } finally {
                    settingsConnection.disconnect()
                }

                val resolver = context.contentResolver
                val mime = resolver.getType(imageUri) ?: "image/png"
                require(mime.startsWith("image/")) { "Sirf image file select karein." }
                val displayName = try {
                    resolver.query(imageUri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                } catch (_: Exception) { null } ?: "app-logo.png"
                val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val logoPath = "appearance/${session.userId}-${System.currentTimeMillis()}-app-logo-$safeName"
                val encodedLogoPath = logoPath.split("/").joinToString("/") {
                    URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                }
                val uploadImage = URL("$base/storage/v1/object/media/$encodedLogoPath").openConnection() as HttpURLConnection
                try {
                    uploadImage.requestMethod = "POST"
                    uploadImage.connectTimeout = 25000
                    uploadImage.readTimeout = 90000
                    uploadImage.doOutput = true
                    uploadImage.setRequestProperty("apikey", key)
                    uploadImage.setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                    uploadImage.setRequestProperty("Content-Type", mime)
                    uploadImage.setRequestProperty("x-upsert", "false")
                    resolver.openInputStream(imageUri)?.use { input ->
                        uploadImage.outputStream.use { output -> input.copyTo(output, 64 * 1024) }
                    } ?: throw Exception("Logo image read nahi ho saki.")
                    val code = uploadImage.responseCode
                    val response = (if (code in 200..299) uploadImage.inputStream else uploadImage.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw Exception("Logo upload HTTP $code: $response")
                } finally {
                    uploadImage.disconnect()
                }

                val logoUrl = publicAppearanceUrl(logoPath)
                settings.put("logo", logoUrl)
                if (!settings.has("name")) settings.put("name", "MS Editor Media Hub")
                val settingsPath = APPEARANCE_SETTINGS_PATH.split("/").joinToString("/") {
                    URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                }
                val saveSettings = URL("$base/storage/v1/object/media/$settingsPath").openConnection() as HttpURLConnection
                try {
                    saveSettings.requestMethod = "POST"
                    saveSettings.connectTimeout = 25000
                    saveSettings.readTimeout = 30000
                    saveSettings.doOutput = true
                    saveSettings.setRequestProperty("apikey", key)
                    saveSettings.setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                    saveSettings.setRequestProperty("Content-Type", "application/json")
                    saveSettings.setRequestProperty("x-upsert", "true")
                    saveSettings.outputStream.use { it.write(settings.toString().toByteArray(Charsets.UTF_8)) }
                    val code = saveSettings.responseCode
                    val response = (if (code in 200..299) saveSettings.inputStream else saveSettings.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw Exception("Logo setting save HTTP $code: $response")
                } finally {
                    saveSettings.disconnect()
                }
                logoUrl
            }
            mainHandler.post { callback(result) }
        }
    }

    fun getPublicMediaUrl(path: String): String {

        val cleanPath = path.trim()

        if (cleanPath.isBlank()) return ""

        // Already a complete URL: do not build it again.
        if (
            cleanPath.startsWith("https://", true) ||
            cleanPath.startsWith("http://", true)
        ) {
            return cleanPath
        }

        val encodedPath = cleanPath
            .removePrefix("/")
            .split("/")
            .joinToString("/") { part ->
                URLEncoder.encode(part, "UTF-8")
                    .replace("+", "%20")
            }

        return SupabaseConfig.SUPABASE_URL.trimEnd('/') +
            "/storage/v1/object/public/media/" +
            encodedPath
    }

    data class UserProfile(
        val username: String = "",
        val displayName: String = "",
        val avatarPath: String = "",
        val coverPath: String = "",
        val bio: String = "",
        val location: String = "",
        val followers: Int = 0,
        val following: Int = 0
    )

    private fun profileRequest(token: String, method: String, path: String, body: String? = null, storage: Boolean = false, mime: String = "application/json", prefer: String? = null): String {
        val base = SupabaseConfig.SUPABASE_URL.trimEnd('/')
        val endpoint = if (storage) "$base/storage/v1/$path" else "$base/rest/v1/$path"
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 20000
            connection.readTimeout = 90000
            connection.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/json")
            if (!storage) {
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Accept-Profile", "public")
                connection.setRequestProperty("Content-Profile", "public")
                if (prefer != null) connection.setRequestProperty("Prefer", prefer)
                else if (body != null) connection.setRequestProperty("Prefer", "resolution=merge-duplicates,return=minimal")
            } else if (body != null) {
                connection.setRequestProperty("Content-Type", mime)
                connection.setRequestProperty("x-upsert", "false")
            }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw Exception("Profile request HTTP $code: $response")
            return response
        } finally { connection.disconnect() }
    }

    fun saveUserIdentity(token: String, userId: String, displayName: String, username: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                val body = JSONObject()
                    .put("id", userId)
                    .put("display_name", displayName.take(80))
                    .put("username", username.take(30))
                profileRequest(token, "POST", "profiles?on_conflict=id", body.toString())
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun saveProfileImages(token: String, userId: String, avatarPath: String, coverPath: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                val body = JSONObject()
                    .put("id", userId)
                    .put("avatar_path", avatarPath)
                    .put("cover_path", coverPath)
                profileRequest(token, "POST", "profiles?on_conflict=id", body.toString())
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun getSignedPrivateMediaUrl(storagePath: String, token: String, callback: (Result<String>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank()) { "Private post dekhne ke liye login zaroori hai." }
                require(storagePath.startsWith("private-user-posts/")) { "Private media path sahi nahi hai." }
                val objectPath = storagePath.removePrefix("private-user-posts/")
                val encoded = objectPath.split("/").joinToString("/") {
                    URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                }
                val base = SupabaseConfig.SUPABASE_URL.trimEnd('/')
                val connection = URL("$base/storage/v1/object/sign/private-user-posts/$encoded").openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 20000
                    connection.readTimeout = 30000
                    connection.doOutput = true
                    connection.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use {
                        it.write(JSONObject().put("expiresIn", 3600).toString().toByteArray(Charsets.UTF_8))
                    }
                    val code = connection.responseCode
                    val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw Exception("Private media HTTP $code: $response")
                    val signed = JSONObject(response).optString("signedURL").ifBlank {
                        JSONObject(response).optString("signedUrl")
                    }
                    require(signed.isNotBlank()) { "Signed media link nahi mili." }
                    if (signed.startsWith("http")) signed else base + if (signed.startsWith("/")) signed else "/$signed"
                } finally { connection.disconnect() }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun getUserProfile(token: String, userId: String, callback: (Result<UserProfile>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                val id = URLEncoder.encode(userId, "UTF-8")
                val rows = JSONArray(profileRequest(token, "GET", "profiles?select=username,display_name,avatar_path,cover_path,bio,location&id=eq.$id"))
                val row = if (rows.length() > 0) rows.getJSONObject(0) else JSONObject()
                val followers = JSONArray(profileRequest(token, "GET", "user_follows?select=follower_id&following_id=eq.$id")).length()
                val following = JSONArray(profileRequest(token, "GET", "user_follows?select=following_id&follower_id=eq.$id")).length()
                UserProfile(
                    row.optString("username"), row.optString("display_name"),
                    row.optString("avatar_path"), row.optString("cover_path"),
                    row.optString("bio"), row.optString("location"), followers, following
                )
            }
            mainHandler.post { callback(result) }
        }
    }

    fun saveUserProfile(token: String, userId: String, bio: String, location: String, avatarPath: String, coverPath: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                val body = JSONObject()
                    .put("id", userId)
                    .put("bio", bio.take(500))
                    .put("location", location.take(100))
                    .put("avatar_path", avatarPath)
                    .put("cover_path", coverPath)
                profileRequest(token, "POST", "profiles?on_conflict=id", body.toString())
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun uploadProfileImage(context: android.content.Context, token: String, userId: String, uri: android.net.Uri, kind: String, callback: (Result<String>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(kind == "avatar" || kind == "cover") { "Invalid profile image type." }
                val resolver = context.contentResolver
                val mime = resolver.getType(uri) ?: "image/jpeg"
                require(mime in listOf("image/jpeg", "image/png", "image/webp", "image/gif")) { "JPG, PNG, WEBP ya GIF image select karein." }
                val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"; else -> "jpg" }
                val path = "$userId/$kind-${java.util.UUID.randomUUID()}.$ext"
                val encoded = path.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                val base = SupabaseConfig.SUPABASE_URL.trimEnd('/')
                val connection = URL("$base/storage/v1/object/profile-images/$encoded").openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 20000
                    connection.readTimeout = 90000
                    connection.doOutput = true
                    connection.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Content-Type", mime)
                    connection.setRequestProperty("x-upsert", "false")
                    resolver.openInputStream(uri)?.use { input -> connection.outputStream.use { output -> input.copyTo(output, 64 * 1024) } }
                        ?: throw Exception("Gallery image read nahi ho saki.")
                    val code = connection.responseCode
                    val response = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw Exception("Image upload HTTP $code: $response")
                } finally { connection.disconnect() }
                path
            }
            mainHandler.post { callback(result) }
        }
    }

    fun getProfileImageUrl(path: String): String {
        val clean = path.trim()
        if (clean.isBlank()) return ""
        if (clean.startsWith("https://") || clean.startsWith("http://")) return clean
        val encoded = clean.removePrefix("/").split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        return SupabaseConfig.SUPABASE_URL.trimEnd('/') + "/storage/v1/object/public/profile-images/" + encoded
    }


    data class InboxUser(val id: String, val username: String, val displayName: String, val avatarPath: String)
    data class InboxMessage(val id: String, val senderId: String, val recipientId: String, val message: String, val createdAt: String, val readAt: String)
    data class InboxConversation(val user: InboxUser, val lastMessage: String, val createdAt: String)
    data class UserNotification(val id: String, val type: String, val title: String, val body: String, val createdAt: String, val readAt: String, val actorId: String = "", val actorUsername: String = "", val actorAvatarPath: String = "", val relatedId: String = "")

    fun searchInboxUsers(token: String, username: String, callback: (Result<List<InboxUser>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val term = URLEncoder.encode(username.trim().removePrefix("@"), "UTF-8")
                val rows = JSONArray(profileRequest(token, "GET", "profiles?select=id,username,display_name,avatar_path&username=ilike.*$term*&limit=25"))
                (0 until rows.length()).map { i ->
                    val row = rows.getJSONObject(i)
                    InboxUser(row.optString("id"), row.optString("username"), row.optString("display_name"), row.optString("avatar_path"))
                }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun getInboxMessages(token: String, userId: String, otherId: String, callback: (Result<List<InboxMessage>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val me = URLEncoder.encode(userId, "UTF-8")
                val other = URLEncoder.encode(otherId, "UTF-8")
                val filter = "or=(and(sender_id.eq.$me,recipient_id.eq.$other),and(sender_id.eq.$other,recipient_id.eq.$me))"
                val rows = JSONArray(profileRequest(token, "GET", "messages?select=id,sender_id,recipient_id,message,created_at,read_at&$filter&order=created_at.asc&limit=300"))
                (0 until rows.length()).map { i ->
                    val row = rows.getJSONObject(i)
                    InboxMessage(row.optString("id"), row.optString("sender_id"), row.optString("recipient_id"), row.optString("message"), row.optString("created_at"), row.optString("read_at"))
                }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun markInboxMessagesRead(token: String, userId: String, otherId: String, callback: (Result<Unit>) -> Unit = {}) {
        executor.execute {
            val result = runCatching {
                val uid = URLEncoder.encode(userId, "UTF-8")
                val other = URLEncoder.encode(otherId, "UTF-8")
                val body = JSONObject().put("read_at", java.time.Instant.now().toString()).toString()
                profileRequest(token, "PATCH", "messages?sender_id=eq.$other&recipient_id=eq.$uid&read_at=is.null", body, prefer = "return=minimal")
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun getUnreadMessageCount(token: String, userId: String, callback: (Result<Int>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = URLEncoder.encode(userId, "UTF-8")
                JSONArray(profileRequest(token, "GET", "messages?select=id&recipient_id=eq.$uid&read_at=is.null&limit=1000")).length()
            }
            mainHandler.post { callback(result) }
        }
    }

    fun getUnreadNotificationCount(token: String, userId: String, callback: (Result<Int>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = URLEncoder.encode(userId, "UTF-8")
                JSONArray(profileRequest(token, "GET", "notifications?select=id&user_id=eq.$uid&read_at=is.null&limit=1000")).length()
            }
            mainHandler.post { callback(result) }
        }
    }

    fun getInboxConversations(token: String, userId: String, callback: (Result<List<InboxConversation>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = URLEncoder.encode(userId, "UTF-8")
                val rows = JSONArray(profileRequest(token, "GET", "messages?select=id,sender_id,recipient_id,message,created_at&or=(sender_id.eq.$uid,recipient_id.eq.$uid)&order=created_at.desc&limit=100"))
                val latest = linkedMapOf<String, JSONObject>()
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val otherId = if (row.optString("sender_id") == userId) row.optString("recipient_id") else row.optString("sender_id")
                    if (otherId.isNotBlank() && !latest.containsKey(otherId)) latest[otherId] = row
                }
                if (latest.isEmpty()) emptyList() else {
                    val ids = latest.keys.joinToString(",")
                    val profiles = JSONArray(profileRequest(token, "GET", "profiles?select=id,username,display_name,avatar_path&id=in.($ids)"))
                    val profileMap = mutableMapOf<String, InboxUser>()
                    for (i in 0 until profiles.length()) {
                        val row = profiles.getJSONObject(i)
                        profileMap[row.optString("id")] = InboxUser(row.optString("id"), row.optString("username"), row.optString("display_name"), row.optString("avatar_path"))
                    }
                    latest.mapNotNull { (otherId, message) ->
                        profileMap[otherId]?.let { InboxConversation(it, message.optString("message"), message.optString("created_at")) }
                    }
                }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun uploadChatAttachment(
        context: android.content.Context,
        token: String,
        userId: String,
        uri: android.net.Uri,
        kind: String,
        onProgress: (Int) -> Unit,
        callback: (Result<String>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                require(kind == "image" || kind == "video") { "Sirf image ya video attach kar sakte hain." }
                require(token.isNotBlank() && userId.isNotBlank()) { "Login session nahi mili." }
                val resolver = context.contentResolver
                val mime = resolver.getType(uri) ?: if (kind == "image") "image/jpeg" else "video/mp4"
                require(if (kind == "image") mime.startsWith("image/") else mime.startsWith("video/")) {
                    "Selected file ka format sahi nahi hai."
                }
                val displayName = try {
                    resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                } catch (_: Exception) { null } ?: if (kind == "image") "image.jpg" else "video.mp4"
                val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
                val path = "user-posts/" + userId + "/chat-media/" + java.util.UUID.randomUUID() + "_" + safeName
                val encoded = path.split("/").joinToString("/") {
                    URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                }
                val base = SupabaseConfig.SUPABASE_URL.trimEnd('/')
                val connection = URL(base + "/storage/v1/object/media/" + encoded).openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 30000
                    connection.readTimeout = 180000
                    connection.doOutput = true
                    connection.setChunkedStreamingMode(64 * 1024)
                    connection.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
                    connection.setRequestProperty("Authorization", "Bearer " + token)
                    connection.setRequestProperty("Content-Type", mime)
                    connection.setRequestProperty("x-upsert", "false")
                    val total = try { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L } catch (_: Exception) { -1L }
                    var sent = 0L
                    resolver.openInputStream(uri)?.use { input ->
                        connection.outputStream.use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                sent += count
                                if (total > 0) onProgress(((sent * 100L / total).coerceIn(0L, 100L)).toInt())
                            }
                        }
                    } ?: throw Exception("Selected media read nahi ho saki.")
                    if (total <= 0L) onProgress(100)
                    val code = connection.responseCode
                    val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw Exception("Storage upload HTTP " + code + ": " + response)
                } finally { connection.disconnect() }
                base + "/storage/v1/object/public/media/" + encoded
            }
            mainHandler.post { callback(result) }
        }
    }

    fun sendInboxMessage(token: String, senderId: String, recipientId: String, message: String, callback: (Result<String>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(message.trim().isNotEmpty()) { "Message likhein." }
                val body = JSONObject().put("sender_id", senderId).put("recipient_id", recipientId).put("message", message.trim().take(4000)).toString()
                val response = profileRequest(token, "POST", "messages", body, prefer = "return=representation")
                val rows = JSONArray(response)
                require(rows.length() > 0) { "Message save hua lekin ID return nahi hui." }
                rows.getJSONObject(0).optString("id").also { require(it.isNotBlank()) }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun deleteOwnInboxMessage(token: String, userId: String, messageId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                require(token.isNotBlank() && userId.isNotBlank() && messageId.isNotBlank()) { "Login ya message ID nahi mili." }
                val id = URLEncoder.encode(messageId, "UTF-8")
                val uid = URLEncoder.encode(userId, "UTF-8")
                val response = profileRequest(token, "DELETE", "messages?id=eq.$id&sender_id=eq.$uid", prefer = "return=representation")
                require(JSONArray(response).length() > 0) { "Sirf apna bheja hua message delete kar sakte hain." }
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun sendMessagePush(token: String, messageId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val endpoint = SupabaseConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/send-message-push"
                val connection = URL(endpoint).openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 20000
                    connection.readTimeout = 30000
                    connection.doOutput = true
                    connection.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(JSONObject().put("message_id", messageId).toString().toByteArray(Charsets.UTF_8)) }
                    val code = connection.responseCode
                    val response = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw Exception("Push notification HTTP $code: $response")
                    val payload = JSONObject(response)
                    val sent = payload.optInt("sent", 0)
                    if (sent <= 0) throw Exception(payload.optString("message").ifBlank { "Recipient ke phone par FCM token register nahi hai." })
                    val errors = payload.optJSONArray("errors")
                    if (errors != null && errors.length() > 0) throw Exception("Kuch device par push send nahi hua: ${errors.optString(0)}")
                    Unit
                } finally { connection.disconnect() }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun sendPostPush(token: String, postId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val endpoint = SupabaseConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/send-post-push"
                val connection = URL(endpoint).openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 20000
                    connection.readTimeout = 30000
                    connection.doOutput = true
                    connection.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(JSONObject().put("post_id", postId).toString().toByteArray(Charsets.UTF_8)) }
                    val code = connection.responseCode
                    val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw Exception("Post push HTTP $code: $response")
                    val payload = JSONObject(response)
                    val sent = payload.optInt("sent", 0)
                    if (sent <= 0) throw Exception(payload.optString("message").ifBlank { "Followers ke phone par notification token nahi hai." })
                    val errors = payload.optJSONArray("errors")
                    if (errors != null && errors.length() > 0) throw Exception("Kuch follower devices par push fail hua: ${errors.optString(0)}")
                    Unit
                } finally { connection.disconnect() }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun sendLoginPush(token: String, currentFcmToken: String, callback: (Result<Unit>) -> Unit = {}) {
        executor.execute {
            val result = runCatching {
                val endpoint = SupabaseConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/send-login-push"
                val connection = URL(endpoint).openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 20000
                    connection.readTimeout = 30000
                    connection.doOutput = true
                    connection.setRequestProperty("apikey", SupabaseConfig.SUPABASE_KEY.trim())
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use {
                        it.write(JSONObject().put("current_fcm_token", currentFcmToken).toString().toByteArray(Charsets.UTF_8))
                    }
                    val code = connection.responseCode
                    val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw Exception("Login push HTTP $code: $response")
                    val payload = JSONObject(response)
                    val sent = payload.optInt("sent", 0)
                    if (sent <= 0) throw Exception(payload.optString("message").ifBlank { "Is account ka koi doosra registered phone nahi hai." })
                    val errors = payload.optJSONArray("errors")
                    if (errors != null && errors.length() > 0) throw Exception("Kuch devices par login alert fail hua: ${errors.optString(0)}")
                    Unit
                } finally { connection.disconnect() }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun getInboxNotifications(token: String, userId: String, callback: (Result<List<UserNotification>>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = URLEncoder.encode(userId, "UTF-8")
                val rows = JSONArray(profileRequest(token, "GET", "notifications?select=id,actor_id,notification_type,title,body,related_id,created_at,read_at&user_id=eq.$uid&order=created_at.desc&limit=300"))
                // Notification rows may contain a literal "null" actor_id from older records.
                // Only query profiles with valid UUID actor IDs; invalid values cause Postgres 22P02.
                val uuidPattern = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$")
                val actorIds = (0 until rows.length())
                    .map { rows.getJSONObject(it).optString("actor_id").trim() }
                    .filter { uuidPattern.matches(it) }
                    .distinct()
                val profiles = if (actorIds.isEmpty()) JSONArray() else JSONArray(profileRequest(token, "GET", "profiles?select=id,username,avatar_path&id=in.(${actorIds.joinToString(",")})"))
                val profileMap = mutableMapOf<String, Pair<String, String>>()
                for (i in 0 until profiles.length()) {
                    val row = profiles.getJSONObject(i)
                    profileMap[row.optString("id")] = row.optString("username") to row.optString("avatar_path")
                }
                (0 until rows.length()).map { i ->
                    val row = rows.getJSONObject(i)
                    val actorId = row.optString("actor_id")
                    val actor = profileMap[actorId] ?: ("" to "")
                    UserNotification(row.optString("id"), row.optString("notification_type"), row.optString("title"), row.optString("body"), row.optString("created_at"), row.optString("read_at"), actorId, actor.first, actor.second, row.optString("related_id"))
                }
            }
            mainHandler.post { callback(result) }
        }
    }

    fun markInboxNotificationsRead(token: String, userId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val uid = URLEncoder.encode(userId, "UTF-8")
                val body = JSONObject().put("read_at", java.time.Instant.now().toString()).toString()
                profileRequest(token, "PATCH", "notifications?user_id=eq.$uid&read_at=is.null", body, prefer = "return=minimal")
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

    fun addLoginNotification(token: String, userId: String, callback: (Result<Unit>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val body = JSONObject().put("user_id", userId).put("notification_type", "login").put("title", "Login alert").put("body", "Your account was opened on this device.").toString()
                profileRequest(token, "POST", "notifications", body, prefer = "return=minimal")
                Unit
            }
            mainHandler.post { callback(result) }
        }
    }

}