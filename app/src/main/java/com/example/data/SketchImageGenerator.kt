package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.example.model.AiErrorKind
import com.example.model.ArtStyle
import com.example.model.DetectionMode
import com.example.model.DrawStroke
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

private const val TAG = "CloudflareSketchGen"
private const val VISION_MODEL = "@cf/meta/llama-3.2-11b-vision-instruct"
private const val FLUX_MODEL = "@cf/black-forest-labs/flux-1-schnell"
private const val SKETCH_RENDER_SIZE_PX = 512
private const val IMAGE_TIMEOUT_MS = 95_000L
private const val SINGLE_CALL_TIMEOUT_SEC = 45L
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
private val QUOTED_TEXT_REGEX = Regex("\"([^\"]{1,48})\"")
private val SKETCH_PHRASE_CLEANUP_REGEX = Regex(
    "(?i)\\b(on a (plain |blank )?white background|against a (plain |blank )?white background|with a (plain |blank )?white background|a (simple |rough |basic |minimalist )?(hand-drawn |black-and-white |black and white )?(line )?(sketch|drawing|doodle|illustration|outline) of|in black and white|black-and-white)\\b"
)

sealed interface GenerationResult {
    data class Success(val bitmap: Bitmap) : GenerationResult
    data class Failure(val message: String, val errorKind: AiErrorKind) : GenerationResult
}

sealed interface VisionResult {
    data class Success(val description: String) : VisionResult
    data class Failure(val message: String, val errorKind: AiErrorKind) : VisionResult
}

class SketchImageGenerator {

    private val httpClient = CloudflareHttpClientFactory.create(
        connectTimeoutSec = 15,
        readTimeoutSec = 45,
        writeTimeoutSec = 25
    ).newBuilder()
        .callTimeout(SINGLE_CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
        .build()

    private val variationDirectives = listOf(
        "harmonious teal, deep indigo and golden amber color palette, warm sunlit lighting, crisp balanced composition",
        "vivid sky blue and emerald green color palette, bright clear daylight, clean balanced framing",
        "pastel gradient palette with light lavender, cyan and coral accents, luminous clean lighting",
        "warm coral-orange and cool slate blue color contrast, crisp editorial lighting, bold visual depth",
        "clean contemporary minimalist palette, focused central subject, crisp gallery-quality contrast"
    )

    /**
     * Step 1: Analyze the user's hand-drawn sketch using Cloudflare Workers AI
     * (@cf/meta/llama-3.2-11b-vision-instruct) so FLUX.1 accurately reflects what was drawn.
     */
    suspend fun describeSketch(
        sketchBitmap: Bitmap,
        detectionMode: DetectionMode,
        session: CloudflareSession,
        onRefreshSession: suspend () -> CloudflareSession?
    ): VisionResult = withContext(Dispatchers.IO) {
        val jpegBytes = compressSketchToJpeg(sketchBitmap, maxDim = 512, quality = 88)
        val imageIntArray = JSONArray().apply {
            for (b in jpegBytes) {
                put(b.toInt() and 0xFF)
            }
        }
        val visionPrompt = when (detectionMode) {
            DetectionMode.IMAGE ->
                "You are turning a user's rough doodle into a rich, finished full-frame artwork. Identify the real-world subject, object, animal, character, or landscape the shapes represent (for example: jagged triangular peaks mean a mountain range landscape, a circle above hills means a sun over hills, wavy lines mean a river or sea, curves mean clouds or trees). Describe that finished, complete real-world scene in 2 vivid English sentences including natural background, sky or environment, foreground details, depth, and spatial layout. Never mention the words sketch, doodle, drawing, lines, strokes, outline, wireframe, graph, or white background—describe only the real, complete subject or environment itself."

            DetectionMode.LETTERS ->
                "This hand-drawn sketch contains intentionally written letters, words, numbers, or a monogram/logo. Carefully read every character from left to right exactly once (without doubling, skipping, or inventing letters). Put the exact transcribed text inside double quotes preserving uppercase/lowercase and spelling, followed by a brief phrase describing its lettering style and layout."
        }

        val payload = JSONObject().apply {
            put("prompt", visionPrompt)
            put("image", imageIntArray)
            put("max_tokens", 140)
        }

        val firstAttempt = executeVisionCall(payload, session)
        if (firstAttempt.kind == CallStatus.LICENSE_REQUIRED) {
            Log.i(TAG, "Accepting Meta Llama 3.2 Vision license automatically and retrying")
            val accepted = acceptMetaVisionLicense(session)
            if (!accepted) {
                Log.w(TAG, "Automatic license acceptance did not return 2xx; retrying vision call anyway")
            }
            val retry = executeVisionCall(payload, session)
            return@withContext retry.toVisionResult()
        }
        if (firstAttempt.kind == CallStatus.UNAUTHORIZED) {
            val refreshed = onRefreshSession()
            if (refreshed != null) {
                val retry = executeVisionCall(payload, refreshed)
                if (retry.kind == CallStatus.LICENSE_REQUIRED) {
                    Log.i(TAG, "Accepting Meta Llama 3.2 Vision license after token refresh")
                    acceptMetaVisionLicense(refreshed)
                    return@withContext executeVisionCall(payload, refreshed).toVisionResult()
                }
                return@withContext retry.toVisionResult()
            }
        }
        firstAttempt.toVisionResult()
    }

    /**
     * Step 2: Generate a stylized variation from the sketch description using
     * Cloudflare Workers AI (@cf/black-forest-labs/flux-1-schnell).
     */
    suspend fun generateVariation(
        sketchDescription: String,
        style: ArtStyle,
        detectionMode: DetectionMode,
        variationIndex: Int,
        session: CloudflareSession,
        onRefreshSession: suspend () -> CloudflareSession?
    ): GenerationResult = withContext(Dispatchers.IO) {
        val variationNote = variationDirectives.getOrElse(variationIndex) { variationDirectives.first() }
        val rawDescription = sketchDescription.trim().trimEnd('.')
        val cleanDescription = if (detectionMode == DetectionMode.IMAGE) {
            rawDescription
                .replace(SKETCH_PHRASE_CLEANUP_REGEX, "")
                .replace(Regex("\\s{2,}"), " ")
                .trim()
                .trimStart(',', ' ')
                .ifBlank { rawDescription }
        } else {
            rawDescription
        }

        val quotedTexts = if (detectionMode == DetectionMode.LETTERS) {
            QUOTED_TEXT_REGEX.findAll(cleanDescription)
                .map { it.groupValues[1].trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(5)
                .toList()
        } else {
            emptyList()
        }

        // LETTERS mode uses max FLUX.1 Schnell steps (8) for crisp spelling fidelity.
        // IMAGE mode uses 6 steps for rich artwork while preserving free daily Neurons.
        val targetSteps = if (detectionMode == DetectionMode.LETTERS) 8 else 6

        val fullPrompt = when (detectionMode) {
            DetectionMode.IMAGE -> buildString {
                append("A complete, lush, fully rendered full-bleed square artwork of ")
                append(cleanDescription)
                append(". ")
                append(style.promptDirective)
                append(", ")
                append(variationNote)
                append(". Rich detailed background and environment filling the entire square frame edge to edge with natural depth, lighting, and atmosphere. Pure visual scenery and subject only, zero text, zero letters, zero words, zero blank white background.")
            }

            DetectionMode.LETTERS -> buildString {
                if (quotedTexts.isNotEmpty()) {
                    val formatted = quotedTexts.joinToString(", ") { "\"$it\"" }
                    append("A clean, family-friendly square typography artwork featuring the exact legible lettering ")
                    append(formatted)
                    append(", accurately spelled with every character rendered clearly and no extra or repeated letters. ")
                    append(cleanDescription)
                    append(". ")
                } else {
                    append("A clean, family-friendly square typography artwork showing ")
                    append(cleanDescription)
                    append(". Render the lettering crisply and accurately spelled with no extra or repeated letters. ")
                }
                append(style.promptDirective)
                append(", ")
                append(variationNote)
                append(". Fill the entire square frame edge to edge, crisp polished quality.")
            }
        }.take(1900)

        val payload = JSONObject().apply {
            put("prompt", fullPrompt)
            put("steps", targetSteps)
        }

        try {
            withTimeout(IMAGE_TIMEOUT_MS) {
                var activeSession = session
                var result = executeFluxCall(payload, activeSession)

                if (result.kind == CallStatus.UNAUTHORIZED) {
                    val refreshed = onRefreshSession()
                    if (refreshed != null) {
                        activeSession = refreshed
                        result = executeFluxCall(payload, activeSession)
                    }
                }

                // Retry transient Cloudflare 5xx / brief rate-limit / network blips once with backoff
                if (result.kind == CallStatus.TRANSIENT) {
                    Log.w(TAG, "FLUX.1 variation $variationIndex hit transient error; retrying once")
                    delay(1_100L)
                    result = executeFluxCall(payload, activeSession)
                }

                // Cloudflare FLUX.1 Schnell can throw transient false-positive #8007 errors on
                // benign art adjectives. Retry once with a simpler, neutral art framing.
                if (result.kind == CallStatus.SAFETY_FILTER) {
                    Log.w(TAG, "FLUX.1 variation $variationIndex hit safety filter (#8007); retrying once with simplified prompt")
                    delay(650L)
                    val simpleStyleName = when (style) {
                        ArtStyle.WATERCOLOR -> "watercolor painting"
                        ArtStyle.ILLUSTRATION -> "flat vector illustration"
                        ArtStyle.SKETCH -> "pencil drawing"
                        ArtStyle.POP_ART -> "colorful pop art illustration"
                        ArtStyle.CARTOON_3D -> "3D animated cartoon"
                    }
                    val colorHint = listOf(
                        "blue and gold color palette",
                        "green and sky blue tones",
                        "warm sunset colors",
                        "cool turquoise and indigo tones",
                        "bright natural daylight colors"
                    ).getOrElse(variationIndex) { "balanced bright colors" }
                    val fallbackPrompt = when (detectionMode) {
                        DetectionMode.IMAGE ->
                            "Wholesome, family-friendly purely visual $simpleStyleName of $cleanDescription, no text or letters, $colorHint, clear lighting, clean square composition."
                        DetectionMode.LETTERS -> {
                            val letterHint = if (quotedTexts.isNotEmpty()) {
                                "reading ${quotedTexts.joinToString(", ") { "\"$it\"" }}, accurately spelled, "
                            } else {
                                ""
                            }
                            "Wholesome, family-friendly $simpleStyleName typography artwork $letterHint$cleanDescription, $colorHint, clear lighting, clean square composition."
                        }
                    }.take(1900)
                    val retryPayload = JSONObject().apply {
                        put("prompt", fallbackPrompt)
                        put("steps", targetSteps)
                    }
                    var retry = executeFluxCall(retryPayload, activeSession)
                    if (retry.kind == CallStatus.TRANSIENT) {
                        delay(1_100L)
                        retry = executeFluxCall(retryPayload, activeSession)
                    }
                    if (retry.kind == CallStatus.SAFETY_FILTER) {
                        return@withTimeout GenerationResult.Failure(
                            "Blocked by Cloudflare safety filter (#8007). Try simplifying the sketch or tapping Retry.",
                            AiErrorKind.GENERIC
                        )
                    }
                    return@withTimeout retry.toGenerationResult()
                }
                result.toGenerationResult()
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.e(TAG, "FLUX.1 variation $variationIndex timed out", e)
            GenerationResult.Failure("Image generation timed out.", AiErrorKind.TIMEOUT)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "FLUX.1 variation $variationIndex failed", e)
            GenerationResult.Failure(
                e.localizedMessage ?: "Cloudflare Workers AI error.",
                AiErrorKind.GENERIC
            )
        }
    }

    private enum class CallStatus {
        OK, UNAUTHORIZED, QUOTA, LICENSE_REQUIRED, SAFETY_FILTER, TRANSIENT, ERROR
    }

    private data class RawCallResult(
        val kind: CallStatus,
        val text: String? = null,
        val bitmap: Bitmap? = null,
        val errorMessage: String? = null
    ) {
        fun toVisionResult(): VisionResult = when (kind) {
            CallStatus.OK -> {
                val desc = text?.trim().orEmpty()
                if (desc.isNotBlank()) VisionResult.Success(desc)
                else VisionResult.Failure("Empty description returned by vision model.", AiErrorKind.GENERIC)
            }
            CallStatus.UNAUTHORIZED -> VisionResult.Failure(
                errorMessage ?: "Cloudflare authorization expired.",
                AiErrorKind.AUTH
            )
            CallStatus.QUOTA -> VisionResult.Failure(
                errorMessage ?: "Daily free Workers AI quota reached.",
                AiErrorKind.QUOTA
            )
            else -> VisionResult.Failure(
                errorMessage ?: "Failed to analyze sketch.",
                AiErrorKind.GENERIC
            )
        }

        fun toGenerationResult(): GenerationResult = when (kind) {
            CallStatus.OK -> {
                val bmp = bitmap
                if (bmp != null) GenerationResult.Success(bmp)
                else GenerationResult.Failure("No image returned by FLUX.1.", AiErrorKind.GENERIC)
            }
            CallStatus.UNAUTHORIZED -> GenerationResult.Failure(
                errorMessage ?: "Cloudflare authorization expired.",
                AiErrorKind.AUTH
            )
            CallStatus.QUOTA -> GenerationResult.Failure(
                errorMessage ?: "Daily free Workers AI quota reached.",
                AiErrorKind.QUOTA
            )
            else -> GenerationResult.Failure(
                errorMessage ?: "FLUX.1 generation failed.",
                AiErrorKind.GENERIC
            )
        }
    }

    private suspend fun executeVisionCall(
        payload: JSONObject,
        session: CloudflareSession
    ): RawCallResult = suspendCancellableCoroutine { cont ->
        val url = "${CloudflareOAuthConfig.API_BASE}/accounts/${session.accountId}/ai/run/$VISION_MODEL"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = httpClient.newCall(request)
        cont.invokeOnCancellation { call.cancel() }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isActive || call.isCanceled()) return
                Log.w(TAG, "Vision call exception", e)
                cont.resume(RawCallResult(CallStatus.ERROR, errorMessage = e.localizedMessage ?: "Network error."))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { res ->
                        val raw = res.body?.string().orEmpty()
                        val json = try { JSONObject(raw) } catch (_: Exception) { null }

                        if (!res.isSuccessful || json?.optBoolean("success", true) == false) {
                            classifyCfError(httpCode = res.code, json = json, allowLicenseCheck = true)
                        } else {
                            val resultObj = json?.optJSONObject("result")
                            val responseText = resultObj?.optString("response")
                                ?.takeIf { it.isNotBlank() }
                                ?: resultObj?.optString("description")?.takeIf { it.isNotBlank() }
                            RawCallResult(CallStatus.OK, text = responseText)
                        }
                    }
                } catch (e: Exception) {
                    if (!call.isCanceled()) {
                        Log.w(TAG, "Vision response parsing failed", e)
                    }
                    RawCallResult(CallStatus.ERROR, errorMessage = e.localizedMessage ?: "Network error.")
                }
                if (cont.isActive) cont.resume(result)
            }
        })
    }

    private fun acceptMetaVisionLicense(session: CloudflareSession): Boolean {
        return try {
            val url = "${CloudflareOAuthConfig.API_BASE}/accounts/${session.accountId}/ai/run/$VISION_MODEL"
            val body = JSONObject().put("prompt", "agree").toString().toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${session.accessToken}")
                .header("Content-Type", "application/json")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { response ->
                Log.i(TAG, "Meta Llama 3.2 Vision license acceptance HTTP ${response.code}")
                response.isSuccessful
            }
        } catch (e: Exception) {
            Log.w(TAG, "License acceptance request failed", e)
            false
        }
    }

    private suspend fun executeFluxCall(
        payload: JSONObject,
        session: CloudflareSession
    ): RawCallResult = suspendCancellableCoroutine { cont ->
        val url = "${CloudflareOAuthConfig.API_BASE}/accounts/${session.accountId}/ai/run/$FLUX_MODEL"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = httpClient.newCall(request)
        cont.invokeOnCancellation { call.cancel() }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isActive || call.isCanceled()) return
                Log.w(TAG, "FLUX.1 transient network exception", e)
                cont.resume(RawCallResult(CallStatus.TRANSIENT, errorMessage = e.localizedMessage ?: "Temporary network error."))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { res ->
                        val raw = res.body?.string().orEmpty()
                        val json = try { JSONObject(raw) } catch (_: Exception) { null }

                        if (!res.isSuccessful || json?.optBoolean("success", true) == false) {
                            classifyCfError(httpCode = res.code, json = json, allowLicenseCheck = false)
                        } else {
                            val base64Image = json?.optJSONObject("result")?.optString("image")
                            if (base64Image.isNullOrBlank()) {
                                RawCallResult(CallStatus.ERROR, errorMessage = "No image payload returned.")
                            } else {
                                val bytes = Base64.decode(base64Image, Base64.DEFAULT)
                                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                if (bitmap != null) {
                                    RawCallResult(CallStatus.OK, bitmap = bitmap)
                                } else {
                                    RawCallResult(CallStatus.ERROR, errorMessage = "Failed to decode generated image.")
                                }
                            }
                        }
                    }
                } catch (e: IOException) {
                    if (!call.isCanceled()) {
                        Log.w(TAG, "FLUX.1 transient read exception", e)
                    }
                    RawCallResult(CallStatus.TRANSIENT, errorMessage = e.localizedMessage ?: "Temporary network error.")
                } catch (e: Exception) {
                    if (!call.isCanceled()) {
                        Log.w(TAG, "FLUX.1 call exception", e)
                    }
                    RawCallResult(CallStatus.ERROR, errorMessage = e.localizedMessage ?: "Network error.")
                }
                if (cont.isActive) cont.resume(result)
            }
        })
    }

    /**
     * Classifies Cloudflare Workers AI errors accurately so HTTP 403 model license
     * agreements (code 5016) or permission errors are never misreported as expired sessions.
     */
    private fun classifyCfError(
        httpCode: Int,
        json: JSONObject?,
        allowLicenseCheck: Boolean
    ): RawCallResult {
        val (errorCode, rawMessage) = extractCfErrorInfo(json, httpCode)
        val lower = rawMessage.lowercase()
        val displayMessage = if (errorCode != null) {
            "HTTP $httpCode (#$errorCode): $rawMessage"
        } else {
            "HTTP $httpCode: $rawMessage"
        }
        Log.w(TAG, "Workers AI error: $displayMessage")

        return when {
            allowLicenseCheck && (
                errorCode == 5016 ||
                    "agree" in lower ||
                    "agreement" in lower ||
                    "license" in lower ||
                    ("meta" in lower && "terms" in lower)
                ) -> RawCallResult(CallStatus.LICENSE_REQUIRED, errorMessage = displayMessage)

            "quota" in lower ||
                "neuron" in lower ||
                ("daily" in lower && "limit" in lower) ->
                RawCallResult(CallStatus.QUOTA, errorMessage = displayMessage)

            httpCode == 429 || httpCode == 500 || httpCode == 502 || httpCode == 503 || httpCode == 504 ->
                RawCallResult(CallStatus.TRANSIENT, errorMessage = displayMessage)

            errorCode == 8007 || errorCode == 3030 || "nsfw" in lower ->
                RawCallResult(CallStatus.SAFETY_FILTER, errorMessage = displayMessage)

            // Only treat HTTP 401 as an expired/invalid OAuth session.
            // HTTP 403 indicates missing model agreement, scope, or account permissions.
            httpCode == 401 ->
                RawCallResult(CallStatus.UNAUTHORIZED, errorMessage = displayMessage)

            else -> RawCallResult(CallStatus.ERROR, errorMessage = displayMessage)
        }
    }

    private fun extractCfErrorInfo(json: JSONObject?, httpCode: Int): Pair<Int?, String> {
        val errors = json?.optJSONArray("errors")
        if (errors != null && errors.length() > 0) {
            val first = errors.optJSONObject(0)
            val code = if (first != null && first.has("code")) first.optInt("code") else null
            val msg = first?.optString("message")?.takeIf { it.isNotBlank() }
                ?: "Cloudflare API error"
            return code to msg
        }
        return null to "Cloudflare API error (HTTP $httpCode)"
    }

    private fun compressSketchToJpeg(bitmap: Bitmap, maxDim: Int, quality: Int): ByteArray {
        val scaled = if (bitmap.width > maxDim || bitmap.height > maxDim) {
            val ratio = min(maxDim.toFloat() / bitmap.width, maxDim.toFloat() / bitmap.height)
            Bitmap.createScaledBitmap(
                bitmap,
                max(1, (bitmap.width * ratio).toInt()),
                max(1, (bitmap.height * ratio).toInt()),
                true
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (scaled !== bitmap) scaled.recycle()
        return out.toByteArray()
    }

    /**
     * Renders vector strokes into a clean square white bitmap with high-contrast strokes.
     * Light strokes drawn on the blurred green overlay are mapped to dark charcoal ink.
     */
    fun renderSketchBitmap(
        strokes: List<DrawStroke>,
        canvasWidth: Float,
        canvasHeight: Float
    ): Bitmap {
        val output = Bitmap.createBitmap(
            SKETCH_RENDER_SIZE_PX,
            SKETCH_RENDER_SIZE_PX,
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(output)
        canvas.drawColor(android.graphics.Color.WHITE)

        if (strokes.isEmpty() || canvasWidth <= 0f || canvasHeight <= 0f) {
            return output
        }

        val scale = min(
            (SKETCH_RENDER_SIZE_PX * 0.88f) / canvasWidth,
            (SKETCH_RENDER_SIZE_PX * 0.88f) / canvasHeight
        )
        val offsetX = (SKETCH_RENDER_SIZE_PX - canvasWidth * scale) / 2f
        val offsetY = (SKETCH_RENDER_SIZE_PX - canvasHeight * scale) / 2f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        strokes.forEach { stroke ->
            if (stroke.points.isEmpty()) return@forEach
            val effectiveColor = when {
                stroke.isEraser -> android.graphics.Color.WHITE
                stroke.color.luminance() > 0.72f -> android.graphics.Color.rgb(24, 26, 28)
                else -> stroke.color.toArgb()
            }
            paint.color = effectiveColor
            paint.strokeWidth = max(5f, stroke.strokeWidthPx * scale)

            if (stroke.points.size == 1) {
                val p = stroke.points.first()
                paint.style = Paint.Style.FILL
                canvas.drawCircle(
                    offsetX + p.x * scale,
                    offsetY + p.y * scale,
                    paint.strokeWidth / 2f,
                    paint
                )
                paint.style = Paint.Style.STROKE
            } else {
                val path = Path()
                val first = stroke.points.first()
                path.moveTo(offsetX + first.x * scale, offsetY + first.y * scale)
                for (i in 1 until stroke.points.size) {
                    val prev = stroke.points[i - 1]
                    val curr = stroke.points[i]
                    val midX = offsetX + ((prev.x + curr.x) / 2f) * scale
                    val midY = offsetY + ((prev.y + curr.y) / 2f) * scale
                    path.quadTo(
                        offsetX + prev.x * scale,
                        offsetY + prev.y * scale,
                        midX,
                        midY
                    )
                }
                val last = stroke.points.last()
                path.lineTo(offsetX + last.x * scale, offsetY + last.y * scale)
                canvas.drawPath(path, paint)
            }
        }

        return output
    }
}
