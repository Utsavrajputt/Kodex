package com.invictus.kodex.github.install

import android.content.Context
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * Applies the update patches made by `.github/actions/apk-patch` (bsdiff, recompressed with zlib): old APK +
 * patch = new APK. The result is checked against the SHA-256 in the patch, so it is byte for byte the signed
 * APK the build produced, or it is rejected.
 */
object ApkPatch {
    private const val CHUNK = 64 * 1024

    /** Name of the artifact holding the patches to the APK artifact [name] (see make_patch.py). */
    fun artifactName(name: String): String = "kpatch." + name.replace('-', '_')

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(CHUNK)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** bsdiff's sign-magnitude little-endian int64. */
    private fun offtin(s: InputStream): Long {
        val b = ByteArray(8)
        DataInputStream(s).readFully(b)
        var v = (b[7].toInt() and 0x7f).toLong()
        for (i in 6 downTo 0) v = v * 256 + (b[i].toInt() and 0xff)
        return if (b[7].toInt() and 0x80 != 0) -v else v
    }

    fun apply(old: File, patch: ByteArray, dest: File) {
        val header = DataInputStream(ByteArrayInputStream(patch))
        val magic = ByteArray(4)
        header.readFully(magic)
        if (String(magic, Charsets.US_ASCII) != "KDP1") throw IOException("Not a patch file")
        val newSize = header.readLong()
        val want = ByteArray(32)
        header.readFully(want)
        val ctrlLen = header.readInt()
        val diffLen = header.readInt()
        val extraLen = header.readInt()
        val start = 4 + 8 + 32 + 12
        if (newSize <= 0 || ctrlLen < 0 || diffLen < 0 || extraLen < 0 ||
            start.toLong() + ctrlLen + diffLen + extraLen != patch.size.toLong()
        ) {
            throw IOException("Damaged patch file")
        }
        // Big buffers: the default 512 bytes makes applying noticeably slower.
        fun stream(from: Int, len: Int) = DataInputStream(
            BufferedInputStream(InflaterInputStream(ByteArrayInputStream(patch, from, len), Inflater(), CHUNK), CHUNK),
        )
        val ctrl = stream(start, ctrlLen)
        val diff = stream(start + ctrlLen, diffLen)
        val extra = stream(start + ctrlLen + diffLen, extraLen)

        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(CHUNK)
        val oldBuf = ByteArray(CHUNK)
        RandomAccessFile(old, "r").use { src ->
            val oldSize = src.length()
            dest.outputStream().buffered().use { out ->
                var newPos = 0L
                var oldPos = 0L
                while (newPos < newSize) {
                    val add = offtin(ctrl)
                    val copy = offtin(ctrl)
                    val seek = offtin(ctrl)
                    if (add < 0 || copy < 0 || add > newSize - newPos || copy > newSize - newPos - add) {
                        throw IOException("Damaged patch file")
                    }
                    var left = add
                    while (left > 0) {
                        val n = minOf(left, CHUNK.toLong()).toInt()
                        diff.readFully(buf, 0, n)
                        // Add the old bytes wherever this window overlaps the old file.
                        val from = maxOf(oldPos, 0L)
                        val to = minOf(oldPos + n, oldSize)
                        if (to > from) {
                            val count = (to - from).toInt()
                            src.seek(from)
                            src.readFully(oldBuf, 0, count)
                            val shift = (from - oldPos).toInt()
                            for (i in 0 until count) buf[shift + i] = (buf[shift + i] + oldBuf[i]).toByte()
                        }
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        oldPos += n
                        left -= n
                    }
                    left = copy
                    while (left > 0) {
                        val n = minOf(left, CHUNK.toLong()).toInt()
                        extra.readFully(buf, 0, n)
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        left -= n
                    }
                    newPos += add + copy
                    oldPos += seek
                }
            }
        }
        if (!md.digest().contentEquals(want)) throw IOException("Patched APK does not match")
    }
}

/** The APKs on the phone a patch could start from, besides the kept downloads. */
class PatchRefs(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("patch_refs", Context.MODE_PRIVATE)

    /** Remembers that artifacts of the family of [artifactName] install [pkg]. */
    fun record(artifactName: String, pkg: String) { prefs.edit().putString(family(artifactName), pkg).apply() }

    /** The installed app of that family, plus Kodex itself (an APK that doesn't fit simply has no patch). */
    fun installed(artifactName: String): List<File> {
        val pkgs = listOfNotNull(prefs.getString(family(artifactName), null), app.packageName).distinct()
        return pkgs.mapNotNull { pkg ->
            runCatching { File(app.packageManager.getApplicationInfo(pkg, 0).sourceDir) }.getOrNull()
        }
    }

    private fun family(name: String) = name.replace(Regex("-[0-9a-f]{7,40}$"), "")
}
