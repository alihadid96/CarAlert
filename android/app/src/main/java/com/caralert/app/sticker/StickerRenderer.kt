package com.caralert.app.sticker

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File
import java.io.FileOutputStream

/**
 * Draws the printable CarAlert sticker. Android's text engine shapes Arabic correctly,
 * so the sticker is rendered on-device (no server-side font issues).
 */
object StickerRenderer {
    /** Sticker width in cm → height is width × RATIO. */
    const val RATIO = 1.32f
    val SIZES_CM = listOf(5, 8, 10, 15)
    private const val DPI = 300

    fun qrBitmap(content: String, sizePx: Int, dark: Int = Color.BLACK): Bitmap {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H, EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8")
        val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val px = IntArray(m.width * m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) px[y * m.width + x] = if (m.get(x, y)) dark else Color.WHITE
        return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
    }

    private fun layout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.05f).setIncludePad(false).build()

    /** Renders the sticker at [widthPx] wide. */
    fun render(url: String, title: String, subtitle: String, widthPx: Int): Bitmap {
        val w = widthPx
        val h = (w * RATIO).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = w * 0.07f
        val pad = w * 0.06f

        // card background
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, bg)
        // gradient header
        val headerH = h * 0.27f
        val grad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), headerH, Color.parseColor("#2563EB"), Color.parseColor("#7C3AED"), Shader.TileMode.CLAMP)
        }
        val header = Path().apply {
            addRoundRect(RectF(0f, 0f, w.toFloat(), headerH), floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
        }
        c.drawPath(header, grad)
        // outer border
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w * 0.012f; color = Color.parseColor("#2563EB") }
        c.drawRoundRect(RectF(border.strokeWidth / 2, border.strokeWidth / 2, w - border.strokeWidth / 2, h - border.strokeWidth / 2), r, r, border)

        // title (white on gradient)
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = w * 0.075f; typeface = Typeface.DEFAULT_BOLD }
        val tl = layout(title, titlePaint, (w - 2 * pad).toInt())
        c.save(); c.translate(pad, (headerH - tl.height) / 2f); tl.draw(c); c.restore()

        // QR
        val qrSize = (w * 0.64f).toInt()
        val qr = qrBitmap(url, qrSize, Color.parseColor("#0F172A"))
        val qrTop = headerH + h * 0.045f
        val qrLeft = (w - qrSize) / 2f
        val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EEF2FF") }
        val fp = w * 0.025f
        c.drawRoundRect(RectF(qrLeft - fp, qrTop - fp, qrLeft + qrSize + fp, qrTop + qrSize + fp), w * 0.04f, w * 0.04f, frame)
        c.drawBitmap(qr, null, RectF(qrLeft, qrTop, qrLeft + qrSize, qrTop + qrSize), Paint(Paint.FILTER_BITMAP_FLAG).apply { isFilterBitmap = false })

        // subtitle
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A"); textSize = w * 0.085f; typeface = Typeface.DEFAULT_BOLD }
        val sl = layout(subtitle, subPaint, (w - 2 * pad).toInt())
        val subTop = qrTop + qrSize + fp + h * 0.03f
        c.save(); c.translate(pad, subTop); sl.draw(c); c.restore()

        // footer
        val footPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#64748B"); textSize = w * 0.04f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        c.drawText("CarAlert", w / 2f, h - h * 0.035f, footPaint)
        return bmp
    }

    fun widthPxFor(cm: Int) = (cm / 2.54f * DPI).toInt()

    private fun stickerDir(ctx: Context) = File(ctx.cacheDir, "stickers").apply { mkdirs() }

    fun pngFile(ctx: Context, url: String, title: String, sub: String, cm: Int, name: String): File {
        val f = File(stickerDir(ctx), "CarAlert-$name-${cm}cm.png")
        FileOutputStream(f).use { render(url, title, sub, widthPxFor(cm)).compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f
    }

    /** A4 PDF with the sticker at its real physical size (print at 100%). */
    fun pdfFile(ctx: Context, url: String, title: String, sub: String, cm: Int, name: String, hint: String): File {
        val f = File(stickerDir(ctx), "CarAlert-$name-${cm}cm.pdf")
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val wPt = cm / 2.54f * 72f
        val hPt = wPt * RATIO
        val left = (595 - wPt) / 2f
        val top = 60f
        val bmp = render(url, title, sub, widthPxFor(cm).coerceAtMost(2400))
        page.canvas.drawBitmap(bmp, null, RectF(left, top, left + wPt, top + hPt), Paint(Paint.FILTER_BITMAP_FLAG))
        // cut guide
        val guide = Paint().apply { style = Paint.Style.STROKE; color = Color.LTGRAY; strokeWidth = 0.5f; pathEffect = DashPathEffect(floatArrayOf(4f, 4f), 0f) }
        page.canvas.drawRect(left - 6, top - 6, left + wPt + 6, top + hPt + 6, guide)
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; textSize = 11f }
        val hl = layout("$hint  (${cm} × ${"%.1f".format(cm * RATIO)} cm)", tp, 480)
        page.canvas.save(); page.canvas.translate((595 - 480) / 2f, top + hPt + 24); hl.draw(page.canvas); page.canvas.restore()
        doc.finishPage(page)
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }

    fun uriFor(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)

    fun share(ctx: Context, f: File, mime: String) {
        val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uriFor(ctx, f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, f.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Saves to the public Downloads folder (Android 10+). Returns false on older Android (use share instead). */
    fun saveToDownloads(ctx: Context, f: File, mime: String): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, f.name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CarAlert")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } ?: return false
        return true
    }
}
