package dev.pitcrew.models

import java.io.ByteArrayOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream

/** Builds the bytes of a `.tar.bz2` archive. */
fun tarBz2(build: TarArchiveOutputStream.() -> Unit): ByteArray {
    val bytes = ByteArrayOutputStream()
    TarArchiveOutputStream(BZip2CompressorOutputStream(bytes)).use(build)
    return bytes.toByteArray()
}

fun TarArchiveOutputStream.dir(name: String) {
    putArchiveEntry(TarArchiveEntry("$name/"))
    closeArchiveEntry()
}

/** Adds a file; [name] is kept verbatim, even if absolute or containing `..`. */
fun TarArchiveOutputStream.file(name: String, content: String) {
    val bytes = content.toByteArray()
    putArchiveEntry(TarArchiveEntry(name, true).apply { size = bytes.size.toLong() })
    write(bytes)
    closeArchiveEntry()
}

fun TarArchiveOutputStream.link(name: String, target: String, type: Byte) {
    putArchiveEntry(TarArchiveEntry(name, type).apply { linkName = target })
    closeArchiveEntry()
}
