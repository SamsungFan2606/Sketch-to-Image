package com.example.data

import android.util.Log
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val TAG = "ResilientDns"

/**
 * Shared OkHttp DNS resolver that tries the Android system DNS first and falls back to
 * authenticated Cloudflare DNS-over-HTTPS (https://1.1.1.1/dns-query) if system DNS fails
 * with UnknownHostException (common in emulators or restrictive mobile networks).
 */
object ResilientCloudflareDns : Dns {

    private val cache = ConcurrentHashMap<String, CachedAddresses>()

    private data class CachedAddresses(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    )

    // Minimal bootstrap client using direct IP literal https://1.1.1.1 (full TLS verification enabled)
    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        // Return cached result when fresh
        val cached = cache[hostname]
        if (cached != null && System.currentTimeMillis() < cached.expiresAtMs && cached.addresses.isNotEmpty()) {
            return cached.addresses
        }

        // 1. Standard Android system DNS first
        try {
            val systemResults = Dns.SYSTEM.lookup(hostname)
            if (systemResults.isNotEmpty()) {
                cache[hostname] = CachedAddresses(systemResults, System.currentTimeMillis() + 60_000L)
                return systemResults
            }
        } catch (e: UnknownHostException) {
            Log.w(TAG, "System DNS failed for $hostname; trying DoH fallback")
        }

        // 2. Authenticated DNS-over-HTTPS fallback via 1.1.1.1 (IPv4 A records)
        val dohResults = resolveViaDoh(hostname)
        if (dohResults.isNotEmpty()) {
            cache[hostname] = CachedAddresses(dohResults, System.currentTimeMillis() + 120_000L)
            return dohResults
        }

        // 3. Secondary DoH fallback via 8.8.8.8 (Google Public DNS-over-HTTPS)
        val googleDohResults = resolveViaDoh(hostname, serverIp = "8.8.8.8", path = "/resolve")
        if (googleDohResults.isNotEmpty()) {
            cache[hostname] = CachedAddresses(googleDohResults, System.currentTimeMillis() + 120_000L)
            return googleDohResults
        }

        throw UnknownHostException("Unable to resolve host \"$hostname\" (system DNS and DoH failed)")
    }

    private fun resolveViaDoh(
        hostname: String,
        serverIp: String = "1.1.1.1",
        path: String = "/dns-query"
    ): List<InetAddress> {
        return try {
            val encodedName = java.net.URLEncoder.encode(hostname, "UTF-8")
            val url = "https://$serverIp$path?name=$encodedName&type=A"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/dns-json")
                .get()
                .build()

            dohClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "DoH $serverIp returned HTTP ${response.code}")
                    return emptyList()
                }
                val raw = response.body?.string().orEmpty()
                val json = JSONObject(raw)
                val answers = json.optJSONArray("Answer") ?: return emptyList()
                val resolved = mutableListOf<InetAddress>()
                for (i in 0 until answers.length()) {
                    val obj = answers.optJSONObject(i) ?: continue
                    val type = obj.optInt("type", -1)
                    val data = obj.optString("data")
                    // Type 1 = IPv4 A record
                    if (type == 1 && data.isNotBlank()) {
                        runCatching {
                            val rawAddr = InetAddress.getByName(data).address
                            resolved.add(InetAddress.getByAddress(hostname, rawAddr))
                        }
                    }
                }
                resolved
            }
        } catch (e: Exception) {
            Log.w(TAG, "DoH $serverIp lookup failed for $hostname", e)
            emptyList()
        }
    }
}

object CloudflareHttpClientFactory {
    fun create(
        connectTimeoutSec: Long = 20L,
        readTimeoutSec: Long = 60L,
        writeTimeoutSec: Long = 30L
    ): OkHttpClient = OkHttpClient.Builder()
        .dns(ResilientCloudflareDns)
        .retryOnConnectionFailure(true)
        .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
        .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
        .writeTimeout(writeTimeoutSec, TimeUnit.SECONDS)
        .build()
}
