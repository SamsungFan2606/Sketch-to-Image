package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom

private const val TAG = "CloudflareAuth"

object CloudflareOAuthConfig {
    // Public OAuth Client ID (PKCE public client, no secret required in APK)
    const val CLIENT_ID = "1eef4996631eeff5d0ac2fb010849ae4"
    const val LOOPBACK_HOST = "127.0.0.1"
    const val LOOPBACK_PORT = 8787
    const val LOOPBACK_PATH = "/oauth/callback"
    const val REDIRECT_URI = "http://127.0.0.1:8787/oauth/callback"
    const val SCOPES = "ai.read ai.write account-settings.read"

    const val AUTH_ENDPOINT = "https://dash.cloudflare.com/oauth2/auth"
    const val TOKEN_ENDPOINT = "https://dash.cloudflare.com/oauth2/token"
    const val REVOKE_ENDPOINT = "https://dash.cloudflare.com/oauth2/revoke"
    const val ACCOUNTS_ENDPOINT = "https://api.cloudflare.com/client/v4/accounts"
    const val API_BASE = "https://api.cloudflare.com/client/v4"
}

sealed interface OAuthCallbackResult {
    data class Success(val session: CloudflareSession) : OAuthCallbackResult
    data class Error(val message: String) : OAuthCallbackResult
}

class CloudflareAuthManager(private val context: Context) {

    private val tokenStore = SecureTokenStore(context.applicationContext)
    private val httpClient = CloudflareHttpClientFactory.create(
        connectTimeoutSec = 20,
        readTimeoutSec = 25,
        writeTimeoutSec = 20
    )

    @Volatile
    private var activeServerSocket: ServerSocket? = null

    fun getCurrentSession(): CloudflareSession? = tokenStore.loadSession()

    fun switchAccount(account: CloudflareAccount): CloudflareSession? =
        tokenStore.switchAccount(account)

    fun cancelLoopbackListener() {
        try {
            activeServerSocket?.close()
        } catch (_: Exception) {
        } finally {
            activeServerSocket = null
        }
    }

    /**
     * Generates a fresh PKCE challenge + CSRF state, opens a loopback-only HTTP socket
     * on 127.0.0.1:8787, and returns the authorization Intent to launch in the browser.
     */
    fun prepareOAuthSession(): Pair<Intent, ServerSocket> {
        cancelLoopbackListener()

        val random = SecureRandom()
        val verifierBytes = ByteArray(48).also { random.nextBytes(it) }
        val codeVerifier = base64UrlNoPad(verifierBytes)
        val challengeBytes = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        val codeChallenge = base64UrlNoPad(challengeBytes)

        val stateBytes = ByteArray(24).also { random.nextBytes(it) }
        val state = base64UrlNoPad(stateBytes)

        tokenStore.savePendingPkce(state = state, codeVerifier = codeVerifier)

        // Bind strictly to loopback 127.0.0.1 (never 0.0.0.0) for RFC 8252 security
        val serverSocket = ServerSocket().apply {
            reuseAddress = true
            soTimeout = 180_000 // 3 minutes to complete login in browser / 2FA
            bind(InetSocketAddress(InetAddress.getByName(CloudflareOAuthConfig.LOOPBACK_HOST), CloudflareOAuthConfig.LOOPBACK_PORT))
        }
        activeServerSocket = serverSocket

        val authUri = Uri.parse(CloudflareOAuthConfig.AUTH_ENDPOINT).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", CloudflareOAuthConfig.CLIENT_ID)
            .appendQueryParameter("redirect_uri", CloudflareOAuthConfig.REDIRECT_URI)
            .appendQueryParameter("scope", CloudflareOAuthConfig.SCOPES)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", codeChallenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .build()

        val browserIntent = Intent(Intent.ACTION_VIEW, authUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return browserIntent to serverSocket
    }

    /**
     * Waits for Cloudflare to redirect the browser to http://127.0.0.1:8787/oauth/callback,
     * sends a clean static HTML confirmation response, validates state, exchanges the code
     * via PKCE, and retrieves the Cloudflare Account ID(s).
     */
    suspend fun awaitCallbackAndExchange(serverSocket: ServerSocket): OAuthCallbackResult =
        withContext(Dispatchers.IO) {
            var callbackUri: Uri? = null
            try {
                while (callbackUri == null && !serverSocket.isClosed) {
                    val client = try {
                        serverSocket.accept()
                    } catch (e: SocketTimeoutException) {
                        return@withContext OAuthCallbackResult.Error("Sign-in timed out. Please try again.")
                    }

                    client.use { socket ->
                        socket.soTimeout = 5_000
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                        val requestLine = reader.readLine().orEmpty()
                        // Drain remaining HTTP headers cleanly
                        while (true) {
                            val line = reader.readLine()
                            if (line.isNullOrEmpty()) break
                        }

                        val parts = requestLine.split(" ")
                        val rawTarget = parts.getOrNull(1).orEmpty()
                        val parsed = Uri.parse("http://${CloudflareOAuthConfig.LOOPBACK_HOST}:${CloudflareOAuthConfig.LOOPBACK_PORT}$rawTarget")

                        if (parsed.path == CloudflareOAuthConfig.LOOPBACK_PATH) {
                            callbackUri = parsed
                            val hasError = !parsed.getQueryParameter("error").isNullOrBlank()
                            val html = if (hasError) buildErrorHtml() else buildSuccessHtml()
                            writeHttpHtmlResponse(socket, if (hasError) 400 else 200, html)
                        } else {
                            // Ignore unrelated requests such as /favicon.ico
                            writeHttpHtmlResponse(socket, 404, buildNotFoundHtml())
                        }
                    }
                }
            } catch (e: Exception) {
                if (serverSocket.isClosed) {
                    return@withContext OAuthCallbackResult.Error("Sign-in cancelled.")
                }
                Log.e(TAG, "Loopback callback error", e)
                return@withContext OAuthCallbackResult.Error(e.localizedMessage ?: "Callback error.")
            } finally {
                try {
                    serverSocket.close()
                } catch (_: Exception) {
                }
                if (activeServerSocket === serverSocket) {
                    activeServerSocket = null
                }
            }

            val uri = callbackUri ?: return@withContext OAuthCallbackResult.Error("Sign-in cancelled.")
            completeOAuthFromUri(uri)
        }

    private fun completeOAuthFromUri(uri: Uri): OAuthCallbackResult {
        val errorParam = uri.getQueryParameter("error")
        if (!errorParam.isNullOrBlank()) {
            tokenStore.consumePendingPkce()
            val description = uri.getQueryParameter("error_description").orEmpty()
            return OAuthCallbackResult.Error(description.ifBlank { errorParam })
        }

        val code = uri.getQueryParameter("code")
        val returnedState = uri.getQueryParameter("state")
        if (code.isNullOrBlank() || returnedState.isNullOrBlank()) {
            tokenStore.consumePendingPkce()
            return OAuthCallbackResult.Error("Missing authorization code or state.")
        }

        val pending = tokenStore.consumePendingPkce()
            ?: return OAuthCallbackResult.Error("OAuth session expired. Please try again.")

        val (expectedState, codeVerifier) = pending
        val stateMatches = MessageDigest.isEqual(
            expectedState.toByteArray(Charsets.UTF_8),
            returnedState.toByteArray(Charsets.UTF_8)
        )
        if (!stateMatches) {
            return OAuthCallbackResult.Error("Security verification failed (state mismatch).")
        }

        val tokenResponse = exchangeCodeForToken(code, codeVerifier)
            ?: return OAuthCallbackResult.Error("Token exchange failed. Verify Redirect URI and Client ID.")

        if (tokenResponse.errorMessage != null) {
            return OAuthCallbackResult.Error(tokenResponse.errorMessage)
        }

        val accessToken = tokenResponse.accessToken
            ?: return OAuthCallbackResult.Error("Empty access token returned by Cloudflare.")

        val accounts = fetchAccounts(accessToken)
        if (accounts.isEmpty()) {
            return OAuthCallbackResult.Error(
                "Could not retrieve Cloudflare Account ID. Ensure account-settings.read is granted."
            )
        }

        val primaryAccount = accounts.first()
        val session = CloudflareSession(
            accessToken = accessToken,
            refreshToken = tokenResponse.refreshToken,
            expiresAtEpochMs = System.currentTimeMillis() + (tokenResponse.expiresInSec * 1000L),
            accountId = primaryAccount.id,
            accountName = primaryAccount.name,
            availableAccounts = accounts
        )
        tokenStore.saveSession(session)
        return OAuthCallbackResult.Success(session)
    }

    suspend fun getValidSession(forceRefresh: Boolean = false): CloudflareSession? =
        withContext(Dispatchers.IO) {
            val current = tokenStore.loadSession() ?: return@withContext null
            val needsRefresh = forceRefresh ||
                (current.expiresAtEpochMs > 0L && System.currentTimeMillis() > current.expiresAtEpochMs - 60_000L)

            if (!needsRefresh) return@withContext current

            val refreshToken = current.refreshToken
                ?: return@withContext if (forceRefresh) null else current
            val refreshed = refreshAccessToken(refreshToken)
                ?: return@withContext if (forceRefresh) null else current
            if (refreshed.accessToken.isNullOrBlank()) {
                return@withContext if (forceRefresh) null else current
            }

            val updated = current.copy(
                accessToken = refreshed.accessToken,
                refreshToken = refreshed.refreshToken ?: current.refreshToken,
                expiresAtEpochMs = System.currentTimeMillis() + (refreshed.expiresInSec * 1000L)
            )
            tokenStore.saveSession(updated)
            updated
        }

    suspend fun revokeAndSignOut() = withContext(Dispatchers.IO) {
        cancelLoopbackListener()
        val current = tokenStore.loadSession()
        if (current != null) {
            try {
                val tokenToRevoke = current.refreshToken ?: current.accessToken
                val body = FormBody.Builder()
                    .add("token", tokenToRevoke)
                    .add("client_id", CloudflareOAuthConfig.CLIENT_ID)
                    .build()
                val req = Request.Builder()
                    .url(CloudflareOAuthConfig.REVOKE_ENDPOINT)
                    .post(body)
                    .build()
                httpClient.newCall(req).execute().close()
            } catch (e: Exception) {
                Log.w(TAG, "Best-effort OAuth revoke failed", e)
            }
        }
        tokenStore.clear()
    }

    private fun writeHttpHtmlResponse(socket: java.net.Socket, statusCode: Int, html: String) {
        val statusText = when (statusCode) {
            200 -> "OK"
            400 -> "Bad Request"
            else -> "Not Found"
        }
        val bodyBytes = html.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)

        val out = socket.getOutputStream()
        out.write(headers)
        out.write(bodyBytes)
        out.flush()
    }

    // Static safe HTML responses (zero reflection of untrusted query parameters)
    private fun buildSuccessHtml(): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1" />
          <title>Connected</title>
          <style>
            body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;
              font-family:system-ui,-apple-system,sans-serif;color:#fff;
              background:linear-gradient(160deg,#4F6644,#3C5236,#2E3F2C);}
            .card{background:rgba(30,36,33,.88);border:1px solid rgba(255,255,255,.22);
              border-radius:28px;padding:36px 28px;max-width:360px;text-align:center;margin:20px;}
            h1{font-size:22px;margin:0 0 12px;}
            p{font-size:15px;opacity:.88;line-height:1.45;margin:0;}
          </style>
        </head>
        <body>
          <div class="card">
            <h1>Cloudflare Connected</h1>
            <p>You can now return to Sketch to Image and start drawing.</p>
          </div>
        </body>
        </html>
    """.trimIndent()

    private fun buildErrorHtml(): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1" />
          <title>Connection Failed</title>
          <style>
            body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;
              font-family:system-ui,-apple-system,sans-serif;color:#fff;
              background:linear-gradient(160deg,#4F6644,#3C5236,#2E3F2C);}
            .card{background:rgba(30,36,33,.88);border:1px solid rgba(255,135,135,.4);
              border-radius:28px;padding:36px 28px;max-width:360px;text-align:center;margin:20px;}
            h1{font-size:22px;margin:0 0 12px;}
            p{font-size:15px;opacity:.88;line-height:1.45;margin:0;}
          </style>
        </head>
        <body>
          <div class="card">
            <h1>Sign-in Not Completed</h1>
            <p>Please return to Sketch to Image to see the details and try again.</p>
          </div>
        </body>
        </html>
    """.trimIndent()

    private fun buildNotFoundHtml(): String = "<!DOCTYPE html><html><body>Not found</body></html>"

    private data class TokenExchangeResponse(
        val accessToken: String? = null,
        val refreshToken: String? = null,
        val expiresInSec: Long = 3600L,
        val errorMessage: String? = null
    )

    private fun exchangeCodeForToken(code: String, codeVerifier: String): TokenExchangeResponse? {
        val formBody = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", CloudflareOAuthConfig.REDIRECT_URI)
            .add("client_id", CloudflareOAuthConfig.CLIENT_ID)
            .add("code_verifier", codeVerifier)
            .build()

        val request = Request.Builder()
            .url(CloudflareOAuthConfig.TOKEN_ENDPOINT)
            .post(formBody)
            .header("Accept", "application/json")
            .build()

        repeat(2) { attempt ->
            try {
                httpClient.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    val json = try { JSONObject(raw) } catch (_: Exception) { null }
                    if (!response.isSuccessful) {
                        val err = json?.optString("error_description")
                            ?.takeIf { it.isNotBlank() }
                            ?: json?.optString("error")?.takeIf { it.isNotBlank() }
                            ?: "HTTP ${response.code}"
                        return TokenExchangeResponse(errorMessage = err)
                    }
                    return TokenExchangeResponse(
                        accessToken = json?.optString("access_token")?.takeIf { it.isNotBlank() },
                        refreshToken = json?.optString("refresh_token")?.takeIf { it.isNotBlank() },
                        expiresInSec = (json?.optLong("expires_in", 3600L) ?: 3600L).takeIf { it > 0L } ?: 3600L
                    )
                }
            } catch (e: UnknownHostException) {
                Log.w(TAG, "DNS failure during token exchange (attempt ${attempt + 1})", e)
                if (attempt == 0) {
                    try { Thread.sleep(800L) } catch (_: InterruptedException) {}
                } else {
                    return TokenExchangeResponse(errorMessage = e.localizedMessage ?: "Unable to reach dash.cloudflare.com.")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Token exchange exception", e)
                return TokenExchangeResponse(errorMessage = e.localizedMessage ?: "Network error during login.")
            }
        }
        return null
    }

    private fun refreshAccessToken(refreshToken: String): TokenExchangeResponse? {
        return try {
            val formBody = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", CloudflareOAuthConfig.CLIENT_ID)
                .build()

            val request = Request.Builder()
                .url(CloudflareOAuthConfig.TOKEN_ENDPOINT)
                .post(formBody)
                .header("Accept", "application/json")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val raw = response.body?.string().orEmpty()
                val json = JSONObject(raw)
                TokenExchangeResponse(
                    accessToken = json.optString("access_token").takeIf { it.isNotBlank() },
                    refreshToken = json.optString("refresh_token").takeIf { it.isNotBlank() },
                    expiresInSec = json.optLong("expires_in", 3600L).takeIf { it > 0L } ?: 3600L
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Refresh token request failed", e)
            null
        }
    }

    private fun fetchAccounts(accessToken: String): List<CloudflareAccount> {
        return try {
            val request = Request.Builder()
                .url(CloudflareOAuthConfig.ACCOUNTS_ENDPOINT)
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Accounts lookup returned HTTP ${response.code}")
                    return emptyList()
                }
                val raw = response.body?.string().orEmpty()
                val json = JSONObject(raw)
                val resultArray = json.optJSONArray("result") ?: return emptyList()
                (0 until resultArray.length()).mapNotNull { idx ->
                    val obj = resultArray.optJSONObject(idx) ?: return@mapNotNull null
                    val id = obj.optString("id")
                    val name = obj.optString("name").ifBlank { id }
                    if (id.isNotBlank()) CloudflareAccount(id, name) else null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch Cloudflare accounts", e)
            emptyList()
        }
    }

    private fun base64UrlNoPad(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}
