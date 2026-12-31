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
import okhttp3.MultipartBody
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
private const val FLUX2_MODEL = "@cf/black-forest-labs/flux-2-dev"
private const val SKETCH_RENDER_SIZE_PX = 512
private const val OUTPUT_SIZE_PX = 512
private const val VISION_TIMEOUT_MS = 45_000L
private const val IMAGE_TIMEOUT_MS = 135_000L
private const val SINGLE_CALL_TIMEOUT_SEC = 65L
private val PNG_MEDIA_TYPE = "image/png".toMediaType()
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

private val SKETCH_PHRASE_CLEANUP_REGEX = Regex(
    pattern = "\\b(rough |simple |crude |hand[- ]?drawn |black[- ]?and[- ]?white |minimalist |abstract )?" +
        "(sketch|doodle|drawing|outline|line[- ]?art|scribble|strokes?|lines?|markings?|stick figure|white background|blank background|plain background)\\b",
    option = RegexOption.IGNORE_CASE
)

private val MULTISPACE_REGEX = Regex("\\s{2,}")

sealed interface VisionResult {
    data class Success(val description: String) : VisionResult
    data class Failure(val message: String, val errorKind: AiErrorKind) : VisionResult
}

sealed interface GenerationResult {
    data class Success(val bitmap: Bitmap) : GenerationResult
    data class Failure(val message: String, val errorKind: AiErrorKind) : GenerationResult
}

class SketchImageGenerator {

    private val httpClient = CloudflareHttpClientFactory.create(
        connectTimeoutSec = 15,
        readTimeoutSec = 65,
        writeTimeoutSec = 30
    ).newBuilder()
        .callTimeout(SINGLE_CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
        .build()

    private val subjectVariationDirectives = listOf(
        "isolated centered hero subject on a clean plain solid soft off-white background, bright even soft studio lighting, subtle soft ground shadow only, zero scenery, zero landscape, zero sky, zero background objects",
        "isolated centered hero subject on a clean plain solid warm cream background, gentle soft studio lighting, minimal uncluttered framing, zero scenery, zero landscape, zero sky, zero background objects",
        "isolated centered hero subject on a clean plain solid very light cool grey background, crisp balanced studio lighting, subtle clean shading, zero scenery, zero landscape, zero sky, zero background objects",
        "isolated centered hero subject on a clean plain solid soft pastel blue-grey background, bright pleasant studio lighting, neat centered framing, zero scenery, zero landscape, zero sky, zero background objects",
        "isolated centered hero subject on a clean plain solid soft pale beige background, smooth clean studio lighting, minimalist uncluttered composition, zero scenery, zero landscape, zero sky, zero background objects"
    )

    private val sceneVariationDirectives = listOf(
        "authentic natural logical colors for every element, bright clean midday sunlight, crisp uncluttered composition, pleasant stylized clarity",
        "authentic natural logical colors for every element, warm soft golden-hour sunlight, clean balanced scenic framing, gentle depth",
        "authentic natural logical colors for every element, fresh clear morning daylight, soft clean horizon depth, refined centered view",
        "authentic natural logical colors for every element, bright pleasant soft daylight, clean smooth shading, balanced wide composition",
        "authentic natural logical colors for every element, warm clear late-afternoon light, harmonious polished stylized finish"
    )

    private val letterVariationDirectives = listOf(
        "harmonious teal, deep indigo and golden amber color palette, warm sunlit lighting, crisp balanced composition",
        "vivid sky blue and emerald green color palette, bright clear daylight, clean balanced framing",
        "pastel gradient palette with light lavender, cyan and coral accents, luminous clean lighting",
        "warm coral-orange and cool slate blue color contrast, crisp editorial lighting, bold visual depth",
        "clean contemporary minimalist palette, focused central subject, crisp gallery-quality contrast"
    )

    /**
     * Step 1 (once per sketch): Uses Llama 3.2 Vision to interpret what the user drew
     * (either a finished real-world scene/object in IMAGE mode, or exact quoted characters
     * in LETTERS mode) so FLUX.2 dev receives clear semantic intent alongside input_image_0.
     */
    suspend fun describeSketch(
        sketchBitmap: Bitmap,
        detectionMode: DetectionMode,
        session: CloudflareSession,
        onRefreshSession: suspend () -> CloudflareSession?
    ): VisionResult = withContext(Dispatchers.IO) {
        val jpegBase64 = compressSketchToJpegBase64(sketchBitmap, maxDim = SKETCH_RENDER_SIZE_PX, quality = 88)
        val systemPrompt = when (detectionMode) {
            DetectionMode.IMAGE ->
                "You are a visual scene interpreter for a Samsung Galaxy AI Drawing Assist style app. The user ALWAYS drew a concrete real-world object, face/expression, character, animal, vehicle, food, flower, building, or natural landscape. NEVER interpret shapes as letters, words, logos, or text. First decide whether it is an isolated single subject/object/face/character/animal (NO outdoor scenery, NO horizon, NO sky, NO landscape) OR a full outdoor/indoor environment scene (such as mountains, sun with sky/clouds, ocean, forest, beach, city, house with yard). Start your response strictly with [SUBJECT] for an isolated object/face/character/animal OR [SCENE] for a full landscape/environment. Then write 1 to 2 concise English sentences describing the subject clearly with natural balanced proportions and explicitly naming the logical, natural real-world color of EVERY element (e.g. golden-yellow sun, clear blue sky, white clouds, grey-brown/snow-capped mountains, green trees, natural skin/hair/fur/object colors). For [SUBJECT], do NOT invent any landscape, sky, room, or extra background scenery. Stay medium-neutral and NEVER use the words sketch, drawing, doodle, outline, line, stroke, scribble, or white background."

            DetectionMode.LETTERS ->
                "You are a precise OCR reader for handwritten text. Read the exact letters, word, or numbers drawn in the image character by character, preserving exact uppercase/lowercase, order, and spacing without doubling, inventing, or dropping any character. Respond concisely with the exact text wrapped in double quotes, plus a brief 1-sentence note on its layout (e.g. curved, stacked, or horizontal)."
        }
        val userPrompt = when (detectionMode) {
            DetectionMode.IMAGE ->
                "Start with [SUBJECT] if this is a single isolated object, smiling face, head, character, or animal, OR [SCENE] if this is a landscape or full environment. Then clearly describe what is shown and the logical natural color of each visible element (do NOT invent a background landscape for [SUBJECT]; no mention of rendering style, lines, sketches, or white backgrounds)."

            DetectionMode.LETTERS ->
                "Transcribe the exact handwritten letters, word, or numbers shown here inside double quotes, carefully verifying every single character."
        }

        val payload = JSONObject().apply {
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(
                        JSONObject().put("role", "user").put(
                            "content",
                            JSONArray().apply {
                                put(JSONObject().put("type", "text").put("text", userPrompt))
                                put(
                                    JSONObject().put("type", "image_url").put(
                                        "image_url",
                                        JSONObject().put("url", "data:image/jpeg;base64,$jpegBase64")
                                    )
                                )
                            }
                        )
                    )
                }
            )
            put("max_tokens", 160)
            put("temperature", 0.1)
        }.toString()

        try {
            withTimeout(VISION_TIMEOUT_MS) {
                var activeSession = session
                var result = executeVisionCall(payload, activeSession)

                if (result.kind == CallStatus.UNAUTHORIZED) {
                    val refreshed = onRefreshSession()
                    if (refreshed != null) {
                        activeSession = refreshed
                        result = executeVisionCall(payload, activeSession)
                    }
                }

                // One-time Meta Llama 3.2 Vision license agreement (#5016)
                if (result.kind == CallStatus.LICENSE_REQUIRED) {
                    Log.i(TAG, "Accepting Meta Llama 3.2 Vision license agreement once")
                    val agreed = executeVisionAgreeCall(activeSession)
                    if (agreed) {
                        delay(450L)
                        result = executeVisionCall(payload, activeSession)
                    }
                }

                if (result.kind == CallStatus.TRANSIENT) {
                    delay(900L)
                    result = executeVisionCall(payload, activeSession)
                }

                when (result.kind) {
                    CallStatus.OK -> {
                        val cleaned = sanitizeVisionDescription(result.text.orEmpty(), detectionMode)
                        if (cleaned.isNotBlank()) {
                            Log.d(TAG, "Vision description ($detectionMode): $cleaned")
                            VisionResult.Success(cleaned)
                        } else {
                            VisionResult.Failure("Empty vision description.", AiErrorKind.GENERIC)
                        }
                    }
                    CallStatus.UNAUTHORIZED ->
                        VisionResult.Failure(result.errorMessage ?: "Cloudflare authorization expired.", AiErrorKind.AUTH)
                    CallStatus.QUOTA ->
                        VisionResult.Failure(result.errorMessage ?: "Daily free Workers AI quota reached.", AiErrorKind.QUOTA)
                    else ->
                        VisionResult.Failure(result.errorMessage ?: "Failed to analyze sketch.", AiErrorKind.GENERIC)
                }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.w(TAG, "Vision description timed out", e)
            VisionResult.Failure("Sketch analysis timed out.", AiErrorKind.TIMEOUT)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Vision description failed", e)
            VisionResult.Failure(e.localizedMessage ?: "Sketch analysis error.", AiErrorKind.GENERIC)
        }
    }

    /**
     * Step 2 (per variation): Generates a stylized artwork using Cloudflare Workers AI
     * (@cf/black-forest-labs/flux-2-dev) via multipart/form-data combining:
     * - Vision semantic description (so FLUX.2 dev knows WHAT is drawn)
     * - Native sketch conditioning input_image_0 (so FLUX.2 dev keeps exact layout & shapes)
     */
    suspend fun generateVariation(
        sketchBitmap: Bitmap,
        sketchDescription: String?,
        style: ArtStyle,
        detectionMode: DetectionMode,
        variationIndex: Int,
        session: CloudflareSession,
        onRefreshSession: suspend () -> CloudflareSession?
    ): GenerationResult = withContext(Dispatchers.IO) {
        val sketchPngBytes = compressSketchToPng(sketchBitmap, maxDim = SKETCH_RENDER_SIZE_PX)
        val rawCleanDescription = sketchDescription?.trim()?.takeIf { it.isNotBlank() }
        val (isIsolatedSubject, cleanDescription) = parseSubjectVsScene(rawCleanDescription, detectionMode)

        val activeDirectives = when {
            detectionMode == DetectionMode.LETTERS -> letterVariationDirectives
            isIsolatedSubject -> subjectVariationDirectives
            else -> sceneVariationDirectives
        }
        val variationNote = activeDirectives.getOrElse(variationIndex) { activeDirectives.first() }

        // FLUX.2 dev is NOT step-distilled: 22/25 steps at 512x512 gives strong shape/letter
        // convergence while fitting inside Cloudflare's 10,000 Neurons/day free tier for a 5-image batch.
        val targetSteps = if (detectionMode == DetectionMode.LETTERS) 25 else 22
        val targetGuidance = if (detectionMode == DetectionMode.LETTERS) 4.0f else 3.5f

        val fullPrompt = buildFlux2Prompt(
            cleanDescription = cleanDescription,
            isIsolatedSubject = isIsolatedSubject,
            style = style,
            detectionMode = detectionMode,
            variationNote = variationNote
        )

        try {
            withTimeout(IMAGE_TIMEOUT_MS) {
                var activeSession = session
                var result = executeFlux2Call(
                    prompt = fullPrompt,
                    sketchPngBytes = sketchPngBytes,
                    steps = targetSteps,
                    guidance = targetGuidance,
                    session = activeSession
                )

                if (result.kind == CallStatus.UNAUTHORIZED) {
                    val refreshed = onRefreshSession()
                    if (refreshed != null) {
                        activeSession = refreshed
                        result = executeFlux2Call(
                            prompt = fullPrompt,
                            sketchPngBytes = sketchPngBytes,
                            steps = targetSteps,
                            guidance = targetGuidance,
                            session = activeSession
                        )
                    }
                }

                // Retry transient Cloudflare 5xx / brief rate-limit / network blips once with backoff
                if (result.kind == CallStatus.TRANSIENT) {
                    Log.w(TAG, "FLUX.2 dev variation $variationIndex hit transient error; retrying once")
                    delay(1_100L)
                    result = executeFlux2Call(
                        prompt = fullPrompt,
                        sketchPngBytes = sketchPngBytes,
                        steps = targetSteps,
                        guidance = targetGuidance,
                        session = activeSession
                    )
                }

                // Retry once with simpler neutral wording if Cloudflare's safety filter misfires
                if (result.kind == CallStatus.SAFETY_FILTER) {
                    Log.w(TAG, "FLUX.2 dev variation $variationIndex hit safety filter; retrying once with simplified prompt")
                    delay(650L)
                    val simpleStyleName = when (style) {
                        ArtStyle.WATERCOLOR -> "clean stylized watercolor illustration"
                        ArtStyle.ILLUSTRATION -> "modern stylized digital illustration"
                        ArtStyle.SKETCH -> "clean neat pencil sketch"
                        ArtStyle.POP_ART -> "crisp bold pop art illustration"
                        ArtStyle.CARTOON_3D -> "smooth stylized 3D cartoon render"
                    }
                    val fallbackMood = when {
                        detectionMode == DetectionMode.LETTERS -> listOf(
                            "blue and gold color palette",
                            "green and sky blue tones",
                            "warm sunset colors",
                            "cool turquoise and indigo tones",
                            "bright natural daylight colors"
                        ).getOrElse(variationIndex) { "balanced bright colors" }
                        isIsolatedSubject -> listOf(
                            "plain solid soft off-white background, no scenery or landscape",
                            "plain solid warm cream background, no scenery or landscape",
                            "plain solid very light grey background, no scenery or landscape",
                            "plain solid soft pale blue-grey background, no scenery or landscape",
                            "plain solid soft beige background, no scenery or landscape"
                        ).getOrElse(variationIndex) { "plain solid single-color background, no scenery" }
                        else -> listOf(
                            "natural logical colors in bright clean daylight",
                            "natural logical colors in warm golden-hour sunlight",
                            "natural logical colors in fresh morning light",
                            "natural logical colors in pleasant soft daylight",
                            "natural logical colors in clear afternoon light"
                        ).getOrElse(variationIndex) { "natural logical colors" }
                    }

                    val fallbackPrompt = when (detectionMode) {
                        DetectionMode.IMAGE -> {
                            val subject = cleanDescription ?: "the subject shown in image 0"
                            if (isIsolatedSubject) {
                                "Samsung Galaxy AI Drawing Assist style $simpleStyleName of $subject, following the layout and shapes of image 0, centered isolated subject on a $fallbackMood, no text or letters, clean stylized polish."
                            } else {
                                "Samsung Galaxy AI Drawing Assist style $simpleStyleName of $subject, following the layout of image 0, clean uncluttered stylized composition, no text or letters, $fallbackMood."
                            }
                        }
                        DetectionMode.LETTERS -> {
                            val subject = cleanDescription ?: "the exact letters shown in image 0"
                            "Clean full-bleed $simpleStyleName typography artwork featuring $subject, preserving the exact letter placement from image 0, $fallbackMood, clear lighting, rich full background."
                        }
                    }.take(1900)

                    var retry = executeFlux2Call(
                        prompt = fallbackPrompt,
                        sketchPngBytes = sketchPngBytes,
                        steps = targetSteps,
                        guidance = targetGuidance,
                        session = activeSession
                    )
                    if (retry.kind == CallStatus.TRANSIENT) {
                        delay(1_100L)
                        retry = executeFlux2Call(
                            prompt = fallbackPrompt,
                            sketchPngBytes = sketchPngBytes,
                            steps = targetSteps,
                            guidance = targetGuidance,
                            session = activeSession
                        )
                    }
                    if (retry.kind == CallStatus.SAFETY_FILTER) {
                        return@withTimeout GenerationResult.Failure(
                            "Blocked by Cloudflare safety filter. Try simplifying the sketch or tapping Retry.",
                            AiErrorKind.GENERIC
                        )
                    }
                    return@withTimeout retry.toGenerationResult()
                }
                result.toGenerationResult()
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.e(TAG, "FLUX.2 dev variation $variationIndex timed out", e)
            GenerationResult.Failure("Image generation timed out.", AiErrorKind.TIMEOUT)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "FLUX.2 dev variation $variationIndex failed", e)
            GenerationResult.Failure(
                e.localizedMessage ?: "Cloudflare Workers AI error.",
                AiErrorKind.GENERIC
            )
        }
    }

    private fun parseSubjectVsScene(
        rawDescription: String?,
        detectionMode: DetectionMode
    ): Pair<Boolean, String?> {
        if (detectionMode != DetectionMode.IMAGE) return false to rawDescription
        if (rawDescription.isNullOrBlank()) {
            // Without Vision description, default to clean single-color background rather than inventing a landscape
            return true to null
        }

        val upper = rawDescription.uppercase()
        val hasSubjectTag = upper.contains("[SUBJECT]")
        val hasSceneTag = upper.contains("[SCENE]")
        val cleaned = rawDescription
            .replace(Regex("\\[SUBJECT\\]|\\[SCENE\\]", RegexOption.IGNORE_CASE), "")
            .replace(MULTISPACE_REGEX, " ")
            .trim()
            .trimStart(':', '-', ',', ' ')

        val isIsolated = when {
            hasSubjectTag -> true
            hasSceneTag -> false
            else -> {
                val lower = cleaned.lowercase()
                val sceneKeywords = listOf(
                    "mountain", "landscape", "horizon", "ocean", "sea ", "beach",
                    "forest", "sky ", "clouds", "sunset", "sunrise", "valley",
                    "river", "lake", "waterfall", "desert", "cityscape", "street",
                    "village", "meadow", "field", "hill", "countryside", "park",
                    "garden", "scenery", "background of"
                )
                sceneKeywords.none { it in lower }
            }
        }
        return isIsolated to cleaned.takeIf { it.isNotBlank() }
    }

    private fun buildFlux2Prompt(
        cleanDescription: String?,
        isIsolatedSubject: Boolean,
        style: ArtStyle,
        detectionMode: DetectionMode,
        variationNote: String
    ): String {
        return when (detectionMode) {
            DetectionMode.IMAGE -> {
                if (isIsolatedSubject) {
                    if (cleanDescription != null) {
                        "In the exact aesthetic of Samsung Galaxy AI Drawing Assist: ${style.promptDirective}. Render $cleanDescription as a clean, polished, centered standalone subject, faithfully following the pose, expression, and proportions of image 0. Use logical natural colors matching each depicted element (no random recoloring). Place ONLY the subject on a flat, clean, uniform single-color background: $variationNote. Smooth refined stylized finish — NOT photorealistic, NOT gritty, NOT crude clipart, strictly zero landscape, zero sky, zero scenery, zero text, zero letters."
                    } else {
                        "In the exact aesthetic of Samsung Galaxy AI Drawing Assist: ${style.promptDirective}. Transform the drawn object, face, or character in image 0 into a clean, polished, centered standalone subject faithfully following its shape, expression, and proportions. Use logical natural colors matching each element (no random recoloring). Place ONLY the subject on a flat, clean, uniform single-color background: $variationNote. Smooth refined stylized finish — NOT photorealistic, NOT gritty, strictly zero landscape, zero sky, zero scenery, zero text, zero letters."
                    }
                } else {
                    if (cleanDescription != null) {
                        "In the exact aesthetic of Samsung Galaxy AI Drawing Assist: ${style.promptDirective}. Render a clean, uncluttered, harmonious full-bleed square artwork of $cleanDescription, following the composition and element placement of image 0 with smooth refined stylized forms. Use logical natural real-world colors matching each element (no random recoloring). $variationNote. Polished stylized illustration/animation finish — NOT photorealistic photography, NOT gritty, NOT crude clipart, zero text, zero letters, zero words."
                    } else {
                        "In the exact aesthetic of Samsung Galaxy AI Drawing Assist: ${style.promptDirective}. Transform the landscape in image 0 into a clean, uncluttered, harmonious full-bleed square artwork with smooth refined stylized forms. Use logical natural real-world colors matching each element (no random recoloring). $variationNote. Polished stylized finish — NOT photorealistic photography, NOT gritty, zero text, zero letters, zero words."
                    }
                }
            }
            DetectionMode.LETTERS -> {
                if (cleanDescription != null) {
                    val quotedMatch = Regex("\"([^\"]+)\"").find(cleanDescription)?.groupValues?.getOrNull(1)
                    val textAnchor = if (!quotedMatch.isNullOrBlank()) {
                        "the exact legible text \"$quotedMatch\""
                    } else {
                        cleanDescription
                    }
                    "A clean, stylized square typography artwork displaying $textAnchor, faithfully matching the exact spelling, uppercase/lowercase, character order, and placement of the handwritten letters in image 0 with zero extra, doubled, or missing letters. $cleanDescription. ${style.promptDirective}, $variationNote. Rich finished background filling the entire square frame edge to edge, crisp sharp legible lettering."
                } else {
                    "Transform the handwritten letters, words, or numbers drawn in image 0 into a clean, stylized square typography artwork, faithfully preserving every character's exact spelling, uppercase/lowercase, order, and placement with no extra, doubled, or missing letters. ${style.promptDirective}, $variationNote. Rich finished background filling the entire square frame edge to edge, crisp legible lettering."
                }
            }
        }.take(1900)
    }

    private fun sanitizeVisionDescription(raw: String, mode: DetectionMode): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return if (mode == DetectionMode.IMAGE) {
            val tagPrefix = when {
                trimmed.uppercase().contains("[SUBJECT]") -> "[SUBJECT] "
                trimmed.uppercase().contains("[SCENE]") -> "[SCENE] "
                else -> ""
            }
            val body = trimmed
                .replace(Regex("\\[SUBJECT\\]|\\[SCENE\\]", RegexOption.IGNORE_CASE), "")
                .replace(SKETCH_PHRASE_CLEANUP_REGEX, "")
                .replace(MULTISPACE_REGEX, " ")
                .replace(" ,", ",")
                .replace(" .", ".")
                .trim()
                .trim(',', ';', ':', '-')
            if (body.isBlank()) "" else "$tagPrefix$body"
        } else {
            trimmed.replace(MULTISPACE_REGEX, " ").trim()
        }
    }

    private enum class CallStatus {
        OK, UNAUTHORIZED, LICENSE_REQUIRED, QUOTA, SAFETY_FILTER, TRANSIENT, ERROR
    }

    private data class RawCallResult(
        val kind: CallStatus,
        val bitmap: Bitmap? = null,
        val text: String? = null,
        val errorMessage: String? = null
    ) {
        fun toGenerationResult(): GenerationResult = when (kind) {
            CallStatus.OK -> {
                val bmp = bitmap
                if (bmp != null) GenerationResult.Success(bmp)
                else GenerationResult.Failure("No image returned by FLUX.2 dev.", AiErrorKind.GENERIC)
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
                errorMessage ?: "FLUX.2 dev generation failed.",
                AiErrorKind.GENERIC
            )
        }
    }

    private suspend fun executeVisionCall(
        jsonBody: String,
        session: CloudflareSession
    ): RawCallResult = suspendCancellableCoroutine { cont ->
        val url = "${CloudflareOAuthConfig.API_BASE}/accounts/${session.accountId}/ai/run/$VISION_MODEL"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${session.accessToken}")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = httpClient.newCall(request)
        cont.invokeOnCancellation { call.cancel() }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isActive || call.isCanceled()) return
                Log.w(TAG, "Vision transient network exception", e)
                cont.resume(RawCallResult(CallStatus.TRANSIENT, errorMessage = e.localizedMessage ?: "Temporary network error."))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { res ->
                        val raw = res.body?.string().orEmpty()
                        val json = try { JSONObject(raw) } catch (_: Exception) { null }
                        if (!res.isSuccessful || json?.optBoolean("success", true) == false) {
                            classifyCfError(httpCode = res.code, json = json, isVision = true)
                        } else {
                            val responseText = json?.optJSONObject("result")?.optString("response").orEmpty()
                            RawCallResult(CallStatus.OK, text = responseText)
                        }
                    }
                } catch (e: IOException) {
                    if (!call.isCanceled()) Log.w(TAG, "Vision transient read exception", e)
                    RawCallResult(CallStatus.TRANSIENT, errorMessage = e.localizedMessage ?: "Temporary network error.")
                } catch (e: Exception) {
                    if (!call.isCanceled()) Log.w(TAG, "Vision call exception", e)
                    RawCallResult(CallStatus.ERROR, errorMessage = e.localizedMessage ?: "Vision error.")
                }
                if (cont.isActive) cont.resume(result)
            }
        })
    }

    private suspend fun executeVisionAgreeCall(session: CloudflareSession): Boolean =
        suspendCancellableCoroutine { cont ->
            val url = "${CloudflareOAuthConfig.API_BASE}/accounts/${session.accountId}/ai/run/$VISION_MODEL"
            val body = JSONObject().put("prompt", "agree").toString().toRequestBody(JSON_MEDIA_TYPE)
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${session.accessToken}")
                .post(body)
                .build()

            val call = httpClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }

            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resume(false)
                }

                override fun onResponse(call: Call, response: Response) {
                    val ok = try {
                        response.use { res ->
                            // Cloudflare often returns 200 or 403/body acknowledging the agreement
                            res.isSuccessful || (res.body?.string()?.lowercase()?.contains("agree") == true)
                        }
                    } catch (_: Exception) {
                        false
                    }
                    if (cont.isActive) cont.resume(ok)
                }
            })
        }

    private suspend fun executeFlux2Call(
        prompt: String,
        sketchPngBytes: ByteArray,
        steps: Int,
        guidance: Float,
        session: CloudflareSession
    ): RawCallResult = suspendCancellableCoroutine { cont ->
        val url = "${CloudflareOAuthConfig.API_BASE}/accounts/${session.accountId}/ai/run/$FLUX2_MODEL"
        val multipartBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("prompt", prompt)
            .addFormDataPart("width", OUTPUT_SIZE_PX.toString())
            .addFormDataPart("height", OUTPUT_SIZE_PX.toString())
            .addFormDataPart("steps", steps.toString())
            .addFormDataPart("guidance", guidance.toString())
            .addFormDataPart(
                "input_image_0",
                "sketch.png",
                sketchPngBytes.toRequestBody(PNG_MEDIA_TYPE)
            )
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${session.accessToken}")
            .post(multipartBody)
            .build()

        val call = httpClient.newCall(request)
        cont.invokeOnCancellation { call.cancel() }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isActive || call.isCanceled()) return
                Log.w(TAG, "FLUX.2 dev transient network exception", e)
                cont.resume(RawCallResult(CallStatus.TRANSIENT, errorMessage = e.localizedMessage ?: "Temporary network error."))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { res ->
                        val contentType = res.header("Content-Type").orEmpty().lowercase()
                        if (!res.isSuccessful) {
                            val raw = res.body?.string().orEmpty()
                            val json = try { JSONObject(raw) } catch (_: Exception) { null }
                            classifyCfError(httpCode = res.code, json = json, isVision = false)
                        } else if (contentType.startsWith("image/")) {
                            val bytes = res.body?.bytes()
                            val bitmap = if (bytes != null && bytes.isNotEmpty()) {
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            } else {
                                null
                            }
                            if (bitmap != null) {
                                RawCallResult(CallStatus.OK, bitmap = bitmap)
                            } else {
                                RawCallResult(CallStatus.ERROR, errorMessage = "Failed to decode generated image.")
                            }
                        } else {
                            val raw = res.body?.string().orEmpty()
                            val json = try { JSONObject(raw) } catch (_: Exception) { null }
                            if (json?.optBoolean("success", true) == false) {
                                classifyCfError(httpCode = res.code, json = json, isVision = false)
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
                    }
                } catch (e: IOException) {
                    if (!call.isCanceled()) {
                        Log.w(TAG, "FLUX.2 dev transient read exception", e)
                    }
                    RawCallResult(CallStatus.TRANSIENT, errorMessage = e.localizedMessage ?: "Temporary network error.")
                } catch (e: Exception) {
                    if (!call.isCanceled()) {
                        Log.w(TAG, "FLUX.2 dev call exception", e)
                    }
                    RawCallResult(CallStatus.ERROR, errorMessage = e.localizedMessage ?: "Network error.")
                }
                if (cont.isActive) cont.resume(result)
            }
        })
    }

    private fun classifyCfError(
        httpCode: Int,
        json: JSONObject?,
        isVision: Boolean
    ): RawCallResult {
        val (errorCode, rawMessage) = extractCfErrorInfo(json, httpCode)
        val lower = rawMessage.lowercase()
        val displayMessage = if (errorCode != null) {
            "HTTP $httpCode (#$errorCode): $rawMessage"
        } else {
            "HTTP $httpCode: $rawMessage"
        }
        Log.w(TAG, "Workers AI error (${if (isVision) "Vision" else "FLUX.2 dev"}): $displayMessage")

        return when {
            isVision && (errorCode == 5016 || (httpCode == 403 && ("agree" in lower || "license" in lower))) ->
                RawCallResult(CallStatus.LICENSE_REQUIRED, errorMessage = displayMessage)

            "quota" in lower ||
                "neuron" in lower ||
                ("daily" in lower && "limit" in lower) ->
                RawCallResult(CallStatus.QUOTA, errorMessage = displayMessage)

            httpCode == 429 || httpCode == 500 || httpCode == 502 || httpCode == 503 || httpCode == 504 ->
                RawCallResult(CallStatus.TRANSIENT, errorMessage = displayMessage)

            errorCode == 8007 || errorCode == 3030 || "nsfw" in lower ->
                RawCallResult(CallStatus.SAFETY_FILTER, errorMessage = displayMessage)

            // Only treat HTTP 401 as an expired/invalid OAuth session.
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

    private fun compressSketchToPng(bitmap: Bitmap, maxDim: Int): ByteArray {
        val scaled = scaleDownIfNeeded(bitmap, maxDim)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
        if (scaled !== bitmap) scaled.recycle()
        return out.toByteArray()
    }

    private fun compressSketchToJpegBase64(bitmap: Bitmap, maxDim: Int, quality: Int): String {
        val scaled = scaleDownIfNeeded(bitmap, maxDim)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (scaled !== bitmap) scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        return if (bitmap.width > maxDim || bitmap.height > maxDim) {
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
    }

    /**
     * Renders vector strokes into a clean square white bitmap (512x512), tightly centered
     * around the drawn strokes with generous margin so Vision and FLUX.2 dev receive a
     * large, crisp, unambiguous sketch regardless of where on the screen it was drawn.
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

        // Compute tight bounding box around non-eraser strokes so small drawings fill the 512x512 frame
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var hasInk = false

        strokes.forEach { stroke ->
            if (stroke.isEraser) return@forEach
            val halfPad = stroke.strokeWidthPx * 0.5f
            stroke.points.forEach { p ->
                hasInk = true
                if (p.x - halfPad < minX) minX = p.x - halfPad
                if (p.y - halfPad < minY) minY = p.y - halfPad
                if (p.x + halfPad > maxX) maxX = p.x + halfPad
                if (p.y + halfPad > maxY) maxY = p.y + halfPad
            }
        }

        val scale: Float
        val offsetX: Float
        val offsetY: Float
        if (hasInk && minX.isFinite() && maxX.isFinite() && minY.isFinite() && maxY.isFinite()) {
            val minSpan = min(canvasWidth, canvasHeight) * 0.28f
            val boundsW = max(maxX - minX, minSpan)
            val boundsH = max(maxY - minY, minSpan)
            val centerX = (minX + maxX) / 2f
            val centerY = (minY + maxY) / 2f
            scale = min(
                (SKETCH_RENDER_SIZE_PX * 0.78f) / boundsW,
                (SKETCH_RENDER_SIZE_PX * 0.78f) / boundsH
            )
            offsetX = SKETCH_RENDER_SIZE_PX / 2f - centerX * scale
            offsetY = SKETCH_RENDER_SIZE_PX / 2f - centerY * scale
        } else {
            scale = min(
                (SKETCH_RENDER_SIZE_PX * 0.88f) / canvasWidth,
                (SKETCH_RENDER_SIZE_PX * 0.88f) / canvasHeight
            )
            offsetX = (SKETCH_RENDER_SIZE_PX - canvasWidth * scale) / 2f
            offsetY = (SKETCH_RENDER_SIZE_PX - canvasHeight * scale) / 2f
        }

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
            paint.strokeWidth = if (stroke.isEraser) {
                max(6f, stroke.strokeWidthPx * scale)
            } else {
                (stroke.strokeWidthPx * scale).coerceIn(6f, 16f)
            }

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
