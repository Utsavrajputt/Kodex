package com.invictus.kodex.ai.agent

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.os.Build
import android.provider.MediaStore
import java.io.File

/** Installs a generated picture as the project's launcher icon, and saves pictures to the device. Blocking: call off the main thread. */
object AppIconApplier {

    data class Applied(val written: List<String>, val note: String)

    private val DENSITIES = listOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192)
    private const val FOREGROUND_PX = 432 // 108dp at xxxhdpi
    private const val FG_NAME = "ic_launcher_ai_foreground"
    private const val BG_COLOR = "ic_launcher_ai_background"

    /**
     * Android project = a folder with src/main/AndroidManifest.xml that declares an application. Prefers the module
     * with a LAUNCHER activity. Null when the project is not an Android app.
     */
    fun findMain(root: File): File? {
        val manifests = root.walkTopDown()
            .maxDepth(5)
            .onEnter { it == root || it.name !in ProjectFiles.SKIP_DIRS }
            .filter { it.isFile && it.name == "AndroidManifest.xml" && it.parentFile?.name == "main" && it.parentFile?.parentFile?.name == "src" }
            .toList()
        val apps = manifests.filter { runCatching { it.readText().contains("<application") }.getOrDefault(false) }
        val launcher = apps.firstOrNull { runCatching { it.readText().contains("android.intent.category.LAUNCHER") }.getOrDefault(false) }
        return (launcher ?: apps.firstOrNull())?.parentFile
    }

    private val ICON_REF = Regex("""android:(?:icon|roundIcon)="@mipmap/([A-Za-z0-9_]+)"""")
    private val BITMAP_EXT = setOf("png", "webp", "jpg", "jpeg")
    private val LAYER_REF = Regex("""<(foreground|background|monochrome)\b[^>]*?android:drawable="@([a-z]+)/([A-Za-z0-9_]+)"""")

    /** Pixel size of a legacy launcher bitmap in a `mipmap-*dpi` folder. */
    private fun legacySize(dir: String): Int = DENSITIES.firstOrNull { dir.endsWith("-" + it.first) || "-${it.first}-" in dir }?.second ?: 192

    /** Pixel size of an adaptive layer (108dp) in a resource folder; nodpi / unqualified = xxxhdpi size. */
    private fun layerSize(dir: String): Int = when {
        "xxxhdpi" in dir -> 432
        "xxhdpi" in dir -> 324
        "xhdpi" in dir -> 216
        "hdpi" in dir -> 162
        "mdpi" in dir -> 108
        else -> FOREGROUND_PX
    }

    /** Every `res/<type>[-qualifier]/<name>.<ext>` file. */
    private fun findRes(res: File, type: String, name: String): List<File> =
        res.listFiles { f -> f.isDirectory && (f.name == type || f.name.startsWith("$type-")) }.orEmpty()
            .flatMap { d -> d.listFiles { f -> f.isFile && f.nameWithoutExtension == name }.orEmpty().toList() }

    fun apply(root: File, png: File): Applied {
        val main = findMain(root) ?: throw IllegalStateException("No Android app module found in this project (looked for src/main/AndroidManifest.xml)")
        val res = File(main, "res")
        val manifest = File(main, "AndroidManifest.xml").readText()
        // Every launcher icon the manifest points at (app + round + activity aliases), each updated in place.
        val names = LinkedHashSet<String>().apply {
            ICON_REF.findAll(manifest).forEach { add(it.groupValues[1]) }
            if (isEmpty()) { add("ic_launcher"); add("ic_launcher_round") }
        }

        val src = BitmapFactory.decodeFile(png.absolutePath) ?: throw IllegalStateException("Can't read the image")
        val written = ArrayList<String>()
        val notes = ArrayList<String>()
        fun rel(f: File) = f.relativeTo(root).path.replace(File.separatorChar, '/')
        /** Writes [bmp] over/next to [target] in the format the project already uses there (webp stays webp). */
        fun writeLike(target: File, bmp: Bitmap) {
            target.parentFile?.mkdirs()
            val ext = target.extension.lowercase()
            val out = if (ext in BITMAP_EXT) target else File(target.parentFile, target.nameWithoutExtension + ".png")
            val format = when (out.extension.lowercase()) {
                "webp" -> webpFormat()
                "jpg", "jpeg" -> Bitmap.CompressFormat.JPEG
                else -> Bitmap.CompressFormat.PNG
            }
            out.outputStream().use { bmp.compress(format, 100, it) }
            written += rel(out)
        }
        val bgHex = cornerColor(src)
        val bgInt = Color.parseColor(bgHex)
        val cornersOpaque = cornerOpaque(src)
        val done = HashSet<String>()

        /** Rewrites one adaptive layer's own resource (colour, bitmap or vector) without renaming it. */
        fun writeLayer(kind: String, type: String, name: String) {
            if (!done.add("$kind:$type/$name")) return
            fun make(size: Int): Bitmap = when (kind) {
                "background" -> Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(bgInt) }
                "monochrome" -> silhouette(scaled(src, size), bgInt, cornersOpaque)
                else -> scaled(src, size)
            }
            if (type == "color") {
                res.walkTopDown().maxDepth(2).filter { it.isFile && it.extension == "xml" && it.parentFile.name.startsWith("values") }.forEach { f ->
                    val t = f.readText()
                    val re = Regex("""(<color\s+name="${Regex.escape(name)}"[^>]*>)[^<]*(</color>)""")
                    if (re.containsMatchIn(t)) { f.writeText(re.replace(t) { it.groupValues[1] + bgHex + it.groupValues[2] }); written += rel(f) }
                }
                return
            }
            val files = findRes(res, type, name)
            val bitmaps = files.filter { it.extension.lowercase() in BITMAP_EXT }
            if (bitmaps.isNotEmpty()) {
                for (f in bitmaps) { val b = make(layerSize(f.parentFile.name)); writeLike(f, b); b.recycle() }
            } else {
                // A vector/XML layer can't hold a picture: same name, now a bitmap.
                files.filter { it.extension.lowercase() == "xml" }.forEach { it.delete(); notes += "${it.name} (vector) replaced by a bitmap of the same name" }
                val dir = if (type == "mipmap") "mipmap-xxxhdpi" else "drawable-nodpi"
                val b = make(FOREGROUND_PX); writeLike(File(res, "$dir/$name.png"), b); b.recycle()
            }
        }

        try {
            for (name in names) {
                val round = name.endsWith("_round")
                val files = findRes(res, "mipmap", name)
                val legacy = files.filter { it.extension.lowercase() in BITMAP_EXT }
                val adaptive = files.filter { it.extension.lowercase() == "xml" }
                if (files.isEmpty()) { applyNewNames(res, main, name, src, bgHex, ::writeLike, written, ::rel); continue }
                for (f in legacy) {
                    val px = legacySize(f.parentFile.name)
                    val square = scaled(src, px)
                    val shaped = masked(square, circle = round)
                    writeLike(f, shaped)
                    square.recycle(); shaped.recycle()
                }
                for (x in adaptive) {
                    LAYER_REF.findAll(x.readText()).forEach { m -> writeLayer(m.groupValues[1], m.groupValues[2], m.groupValues[3]) }
                }
            }
            // Store listing icon: only refreshed when the project already has one.
            val store = File(main, "ic_launcher-playstore.png")
            if (store.exists()) { val b = scaled(src, 512); writeLike(store, b); b.recycle() }
        } finally {
            src.recycle()
        }
        return Applied(
            written.distinct(),
            "Updated ${written.distinct().size} files under ${rel(res)} keeping the project's existing icon names and formats." +
                (if (notes.isEmpty()) "" else " " + notes.joinToString("; ") + ".") + " Rebuild to see the new icon. You can revert it from Git.",
        )
    }

    /** Project has no files for this icon name at all: create them (legacy bitmaps + adaptive XML with new layer names). */
    private fun applyNewNames(
        res: File, main: File, name: String, src: Bitmap, bgHex: String,
        writeLike: (File, Bitmap) -> Unit, written: MutableList<String>, rel: (File) -> String,
    ) {
        val round = name.endsWith("_round")
        for ((dpi, px) in DENSITIES) {
            val square = scaled(src, px)
            val shaped = masked(square, circle = round)
            writeLike(File(res, "mipmap-$dpi/$name.png"), shaped)
            square.recycle(); shaped.recycle()
        }
        val fg = scaled(src, FOREGROUND_PX)
        writeLike(File(res, "drawable-nodpi/$FG_NAME.png"), fg)
        fg.recycle()
        val colors = File(res, "values/$BG_COLOR.xml")
        colors.parentFile?.mkdirs()
        colors.writeText("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n    <color name=\"$BG_COLOR\">$bgHex</color>\n</resources>\n")
        written += rel(colors)
        val xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
            "<adaptive-icon xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
            "    <background android:drawable=\"@color/$BG_COLOR\" />\n" +
            "    <foreground android:drawable=\"@drawable/$FG_NAME\" />\n" +
            "</adaptive-icon>\n"
        val dir = File(res, "mipmap-anydpi-v26").also { it.mkdirs() }
        File(dir, "$name.xml").also { it.writeText(xml); written += rel(it) }
    }

    /** Scaled copy that is never [src] itself (createScaledBitmap returns the same object at equal size, and callers recycle). */
    private fun scaled(src: Bitmap, size: Int): Bitmap =
        Bitmap.createScaledBitmap(src, size, size, true).let { if (it === src) src.copy(Bitmap.Config.ARGB_8888, false) else it }

    @Suppress("DEPRECATION")
    private fun webpFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP

    /** Alpha-only copy of the artwork for the themed (monochrome) layer: whatever differs from the backdrop. */
    private fun silhouette(art: Bitmap, bg: Int, cornersOpaque: Boolean): Bitmap {
        val out = Bitmap.createBitmap(art.width, art.height, Bitmap.Config.ARGB_8888)
        for (x in 0 until art.width) for (y in 0 until art.height) {
            val p = art.getPixel(x, y)
            val diff = maxOf(kotlin.math.abs(Color.red(p) - Color.red(bg)), kotlin.math.abs(Color.green(p) - Color.green(bg)), kotlin.math.abs(Color.blue(p) - Color.blue(bg)))
            val a = if (cornersOpaque) (Color.alpha(p) * minOf(255, diff * 3) / 255) else Color.alpha(p)
            out.setPixel(x, y, Color.argb(a, 0, 0, 0))
        }
        art.recycle()
        return out
    }

    private fun cornerOpaque(bmp: Bitmap): Boolean =
        listOf(0 to 0, bmp.width - 1 to 0, 0 to bmp.height - 1, bmp.width - 1 to bmp.height - 1)
            .count { (x, y) -> Color.alpha(bmp.getPixel(x, y)) > 200 } >= 3

    /** Rounded-square (or circular) copy for the legacy launcher bitmaps. */
    private fun masked(src: Bitmap, circle: Boolean): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
        val radius = if (circle) src.width / 2f else src.width * 0.18f
        val shape = Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }
        c.drawPath(shape, p)
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        c.drawBitmap(src, 0f, 0f, p)
        return out
    }

    /** Average colour of the four corners as #RRGGBB (the adaptive background behind the artwork). */
    private fun cornerColor(bmp: Bitmap): String {
        val n = 8
        var r = 0L; var g = 0L; var b = 0L; var count = 0
        val xs = listOf(0, bmp.width - n)
        val ys = listOf(0, bmp.height - n)
        for (x0 in xs) for (y0 in ys) for (x in x0 until x0 + n) for (y in y0 until y0 + n) {
            val px = bmp.getPixel(x.coerceIn(0, bmp.width - 1), y.coerceIn(0, bmp.height - 1))
            r += (px shr 16) and 0xFF; g += (px shr 8) and 0xFF; b += px and 0xFF; count++
        }
        return "#%02X%02X%02X".format((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
    }

    /** Copies [file] into Pictures/Kodex (PNG) or Download/Kodex (anything else). */
    fun saveToDevice(app: Application, file: File, displayName: String, mime: String): Boolean {
        val isImage = mime.startsWith("image/") && mime != "image/svg+xml"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (isImage) "Pictures/Kodex" else "Download/Kodex")
        }
        val collection = if (isImage) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = app.contentResolver.insert(collection, values) ?: return false
        val ok = runCatching {
            app.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } != null
        }.getOrDefault(false)
        if (!ok) app.contentResolver.delete(uri, null, null)
        return ok
    }
}
