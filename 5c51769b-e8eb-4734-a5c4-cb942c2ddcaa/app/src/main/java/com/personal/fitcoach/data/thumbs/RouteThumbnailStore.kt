package com.personal.fitcoach.data.thumbs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.personal.fitcoach.data.repo.ActivityRepository
import com.personal.fitcoach.domain.track.TrackPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos
import kotlin.math.max

/**
 * Draws a small route picture for a Feed card and caches it as a PNG file in
 * `filesDir/thumbs/thumb_<activityId>_<hash>.png`. No network is needed.
 * The file name holds a hash of the route, so a changed route makes a new file.
 */
@Singleton
class RouteThumbnailStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: ActivityRepository
) {
    /** Returns the file path of the thumbnail, or null when the activity has no usable route. */
    suspend fun thumbnailPath(activityId: Long): String? = withContext(Dispatchers.IO) {
        try {
            val points = repository.routePoints(activityId)
            if (points.size < 2) return@withContext null
            val hash = pointsHash(points)
            val dir = File(context.filesDir, "thumbs").apply { mkdirs() }
            val file = File(dir, "thumb_${activityId}_$hash.png")
            if (file.exists() && file.length() > 0L) return@withContext file.absolutePath
            val bitmap = render(points) ?: return@withContext null
            // An old picture of this activity is not used any more.
            dir.listFiles { f -> f.name.startsWith("thumb_${activityId}_") }?.forEach { it.delete() }
            try {
                FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            } finally {
                bitmap.recycle()
            }
            file.absolutePath
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private fun pointsHash(points: List<TrackPoint>): String {
        val digest = MessageDigest.getInstance("MD5")
        val buffer = ByteBuffer.allocate(24)
        for (p in points) {
            buffer.clear()
            buffer.putLong(p.time)
            buffer.putLong(java.lang.Double.doubleToLongBits(p.lat))
            buffer.putLong(java.lang.Double.doubleToLongBits(p.lon))
            digest.update(buffer.array())
        }
        return digest.digest().take(6).joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun render(points: List<TrackPoint>): Bitmap? {
        val size = 256
        val pad = 24f
        var minLat = Double.MAX_VALUE
        var maxLat = -Double.MAX_VALUE
        var minLon = Double.MAX_VALUE
        var maxLon = -Double.MAX_VALUE
        for (p in points) {
            if (p.lat < minLat) minLat = p.lat
            if (p.lat > maxLat) maxLat = p.lat
            if (p.lon < minLon) minLon = p.lon
            if (p.lon > maxLon) maxLon = p.lon
        }
        val midLat = (minLat + maxLat) / 2.0
        val lonScale = cos(Math.toRadians(midLat))
        val spanLat = maxLat - minLat
        val spanLon = (maxLon - minLon) * lonScale
        val largestSpan = max(spanLat, spanLon)
        if (largestSpan <= 0.0) return null

        val scale = (size - 2f * pad) / largestSpan
        val drawnWidth = spanLon * scale
        val drawnHeight = spanLat * scale
        val offsetX = (size - drawnWidth) / 2f
        val offsetY = (size - drawnHeight) / 2f

        fun px(lon: Double): Float = (offsetX + (lon - minLon) * lonScale * scale).toFloat()
        fun py(lat: Double): Float = (offsetY + (maxLat - lat) * scale).toFloat()

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 8f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = 0xFF0B57D0.toInt()
        }
        val path = Path()
        path.moveTo(px(points[0].lon), py(points[0].lat))
        for (i in 1 until points.size) {
            path.lineTo(px(points[i].lon), py(points[i].lat))
        }
        canvas.drawPath(path, linePaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        drawDot(canvas, dotPaint, px(points.first().lon), py(points.first().lat), 0xFF2E7D32.toInt())
        drawDot(canvas, dotPaint, px(points.last().lon), py(points.last().lat), 0xFFC62828.toInt())
        return bitmap
    }

    private fun drawDot(canvas: Canvas, paint: Paint, x: Float, y: Float, color: Int) {
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawCircle(x, y, 13f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.color = Color.WHITE
        canvas.drawCircle(x, y, 13f, paint)
    }
}
