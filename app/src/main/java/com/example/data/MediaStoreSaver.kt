package com.example.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "MediaStoreSaver"
private const val ALBUM_FOLDER = "SketchToImage"

object MediaStoreSaver {

    suspend fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        includeWatermark: Boolean,
        suffix: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        val exportBitmap = if (includeWatermark) {
            applyWatermark(bitmap, context.getString(R.string.ai_generated_content))
        } else {
            bitmap
        }

        try {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val fileName = if (suffix.isNotBlank()) {
                "SketchAI_${timestamp}_$suffix.png"
            } else {
                "SketchAI_$timestamp.png"
            }

            val resolver = context.contentResolver
            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/$ALBUM_FOLDER"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }

            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }

            val uri = resolver.insert(collection, contentValues) ?: return@withContext false

            val saved = resolver.openOutputStream(uri)?.use { stream ->
                exportBitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            } ?: false

            if (saved && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val updateValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, updateValues, null, null)
            } else if (!saved) {
                resolver.delete(uri, null, null)
            }

            saved
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving bitmap to gallery", e)
            false
        } finally {
            if (includeWatermark && exportBitmap !== bitmap) {
                exportBitmap.recycle()
            }
        }
    }

    suspend fun shareBitmap(
        context: Context,
        bitmap: Bitmap,
        includeWatermark: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val exportBitmap = if (includeWatermark) {
            applyWatermark(bitmap, context.getString(R.string.ai_generated_content))
        } else {
            bitmap
        }

        try {
            val cacheDir = File(context.cacheDir, "shared_images").apply { mkdirs() }
            val imageFile = File(cacheDir, "sketch_ai_share.png")
            FileOutputStream(imageFile).use { stream ->
                exportBitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                imageFile
            )

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(
                shareIntent,
                context.getString(R.string.menu_share_image)
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed sharing bitmap", e)
            false
        } finally {
            if (includeWatermark && exportBitmap !== bitmap) {
                exportBitmap.recycle()
            }
        }
    }

    suspend fun loadBitmapFromUri(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val maxDim = 1024
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxDim || bounds.outHeight / sampleSize > maxDim) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed loading background bitmap from URI", e)
            null
        }
    }

    private fun applyWatermark(source: Bitmap, label: String): Bitmap {
        val copy = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(copy)
        val scale = copy.width / 1024f
        val textSize = 26f * scale
        val marginX = 30f * scale
        val marginBottom = 26f * scale
        val iconSize = 22f * scale
        val baselineY = copy.height - marginBottom

        val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(215, 255, 255, 255)
            style = Paint.Style.FILL
            setShadowLayer(4f * scale, 0f, 1.5f * scale, android.graphics.Color.argb(130, 0, 0, 0))
        }

        val cx = marginX + iconSize / 2f
        val cy = baselineY - textSize * 0.34f
        drawFourPointStar(canvas, cx, cy, iconSize * 0.48f, sparklePaint)
        drawFourPointStar(
            canvas,
            cx + iconSize * 0.45f,
            cy + iconSize * 0.32f,
            iconSize * 0.22f,
            sparklePaint
        )

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(220, 255, 255, 255)
            this.textSize = textSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            setShadowLayer(4f * scale, 0f, 1.5f * scale, android.graphics.Color.argb(130, 0, 0, 0))
        }
        canvas.drawText(label, marginX + iconSize * 1.15f, baselineY, textPaint)
        return copy
    }

    private fun drawFourPointStar(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        paint: Paint
    ) {
        val inner = r * 0.28f
        val path = Path().apply {
            moveTo(cx, cy - r)
            quadTo(cx + inner * 0.5f, cy - inner * 0.5f, cx + r, cy)
            quadTo(cx + inner * 0.5f, cy + inner * 0.5f, cx, cy + r)
            quadTo(cx - inner * 0.5f, cy + inner * 0.5f, cx - r, cy)
            quadTo(cx - inner * 0.5f, cy - inner * 0.5f, cx, cy - r)
            close()
        }
        canvas.drawPath(path, paint)
    }
}
