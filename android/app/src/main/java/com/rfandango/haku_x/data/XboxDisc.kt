package com.rfandango.haku_x.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Locale

/** O certificado de um XBE: título, Title ID, versão e regiões. */
data class CertificadoXbe(
  val titulo: String?,
  val titleId: Long,
  val versao: Long,
  val regioes: Int,
)

/**
 * An Xbox disc image, read as far as the library needs: default.xbe's
 * certificate and the title image the dashboard shows. The game partition starts at
 * 0 in an XISO, or after the video partition in a full dump (the offsets
 * the core's xdvdfs.c probes). A folder game's loose default.xbe is read the
 * same way (openXbe): the XBE starts at 0 and there is no partition.
 */
class XboxDisc private constructor(
  private val ch: FileChannel,
  private val partition: Long,
  /** Onde o XBE começa quando ele é um arquivo solto (0); null: procurar na partição. */
  private val xbeSolto: Long? = null,
) {

  /** Where the game partition starts: 0 in an XISO, past the video partition in a full dump. */
  val partitionOffset: Long get() = partition

  /** default.xbe's first byte in the image, or null. */
  private val xbeOffset: Long? by lazy {
    xbeSolto?.let { return@lazy it }
    // Volume descriptor at sector 32: magic, root directory sector and size.
    val vd = readAt(ch, partition + VOLUME + MAGIC.length, 8) ?: return@lazy null
    val rootSector = vd.int.toLong() and MASK
    val rootSize = vd.int.toLong() and MASK
    if (rootSize == 0L || rootSize > 256 * 1024) return@lazy null
    val dir = readAt(ch, partition + rootSector * SECTOR, rootSize.toInt()) ?: return@lazy null
    findEntry(dir, "default.xbe")?.let { partition + it * SECTOR }
  }

  /** default.xbe's headers (base address 0x104, size 0x108) and where it starts. */
  private class Xbe(val start: Long, val base: Long, val headers: ByteBuffer)

  private val xbe: Xbe? by lazy {
    val at = xbeOffset ?: return@lazy null
    val h = readAt(ch, at, 0x178) ?: return@lazy null
    if (h.getInt(0) != XBE_MAGIC) return@lazy null
    val size = h.getInt(0x108).toLong() and MASK
    if (size < 0x178 || size > MAX_READ) return@lazy null
    Xbe(at, h.getInt(0x104).toLong() and MASK, readAt(ch, at, size.toInt()) ?: return@lazy null)
  }

  /** O certificado do XBE (parseCertificado), da imagem ou do arquivo solto. */
  private val certificado: CertificadoXbe? by lazy {
    xbe?.let { parseCertificado(it.headers, it.base) }
  }

  /** O XBE foi lido e é válido (magic e cabeçalhos)? */
  val temXbeValido: Boolean get() = xbe != null

  val titleId: Long
    get() = certificado?.titleId ?: 0L

  /**
   * The certificate's version: it tells one title's releases apart, its
   * revisions and its discs (Dead or Alive Ultimate's two share 54430006:
   * versions 5 and 6).
   */
  val version: Long
    get() = certificado?.versao ?: 0L

  val titleName: String?
    get() = certificado?.titulo

  /** XBE_REGION_NA (1), _JAPAN (2), _RESTOFWORLD (4); the manufacturing bit dropped. */
  val regions: Int
    get() = certificado?.regioes ?: 0

  /**
   * The keys saves are signed with, by title ID (raw: the kernel derives each with the BIOS's
   * certificate key, SaveResigner.authKey): the title's own (certificate +0xC0), and per alternate
   * title ID (+0x5C, 16 of them) the key for that title's saves (+0xD0, 16 bytes each).
   */
  val saveKeys: Map<Long, ByteArray>
    get() {
      val x = xbe ?: return emptyMap()
      val c = headerOffset(x, x.headers.getInt(0x118), 0x1D0) ?: return emptyMap()
      val h = x.headers
      fun key(at: Int) = ByteArray(16) { h.get(at + it) }
      val out = LinkedHashMap<Long, ByteArray>()
      out[h.getInt(c + 8).toLong() and MASK] = key(c + 0xC0)
      for (i in 0 until 16) {
        val alt = h.getInt(c + 0x5C + i * 4).toLong() and MASK
        if (alt != 0L && alt !in out) out[alt] = key(c + 0xD0 + i * 16)
      }
      return out
    }

  /** The title image ($$XTIMAGE, else the save image $$XSIMAGE), or null. */
  fun titleImage(): Bitmap? =
    (section("\$\$XTIMAGE") ?: section("\$\$XSIMAGE"))?.let(XprImage::decode)

  /** A section's raw bytes by name: section headers at 0x120, 0x11C of them, 0x38 bytes each. */
  private fun section(name: String): ByteBuffer? {
    val x = xbe ?: return null
    val h = x.headers
    val count = h.getInt(0x11C)
    if (count !in 1..1024) return null
    val table = headerOffset(x, h.getInt(0x120), count * 0x38) ?: return null
    for (i in 0 until count) {
      val s = table + i * 0x38
      val nameAt = headerOffset(x, h.getInt(s + 0x14), 1) ?: continue
      if (cString(h, nameAt) != name) continue
      val raw = h.getInt(s + 0x0C).toLong() and MASK
      val size = h.getInt(s + 0x10).toLong() and MASK
      if (size == 0L || size > MAX_READ) return null
      return readAt(ch, x.start + raw, size.toInt())
    }
    return null
  }

  /** A header address (a virtual address in the XBE) as an offset into the headers. */
  private fun headerOffset(x: Xbe, va: Int, len: Int): Int? {
    val off = (va.toLong() and MASK) - x.base
    return if (off >= 0 && off + len <= x.headers.capacity()) off.toInt() else null
  }

  private fun cString(b: ByteBuffer, at: Int): String {
    val sb = StringBuilder()
    var i = at
    while (i < b.capacity() && sb.length < 32) {
      val c = b.get(i++).toInt()
      if (c == 0) break
      sb.append(c.toChar())
    }
    return sb.toString()
  }

  companion object {
    private const val SECTOR = 2048L
    private const val VOLUME = 0x10000L
    private const val MAGIC = "MICROSOFT*XBOX*MEDIA"
    private const val XBE_MAGIC = 0x48454258 // "XBEH"
    private const val MASK = 0xFFFFFFFFL
    private const val MAX_READ = 4L shl 20
    private val PARTITIONS = longArrayOf(0L, 0x18300000L, 0xFD90000L, 0x2080000L)

    /** Opens the image at uri and runs use on it; null when it isn't an Xbox disc or can't be read. */
    fun <T> open(context: Context, uri: Uri, use: (XboxDisc) -> T): T? = try {
      context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
        FileInputStream(pfd.fileDescriptor).use { fis ->
          val ch = fis.channel
          partitionOf(ch)?.let { use(XboxDisc(ch, it)) }
        }
      }
    } catch (_: Exception) {
      null
    }

    /**
     * Abre um default.xbe solto (o jogo em pasta) e roda use nele, com o
     * mesmo certificado/seções da imagem; null quando não é um XBE válido
     * (magic/cabeçalhos) ou não pôde ser lido.
     */
    fun <T> openXbe(context: Context, uri: Uri, use: (XboxDisc) -> T): T? = try {
      context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
        FileInputStream(pfd.fileDescriptor).use { fis ->
          val disc = XboxDisc(fis.channel, 0L, xbeSolto = 0L)
          if (disc.temXbeValido) use(disc) else null
        }
      }
    } catch (_: Exception) {
      null
    }

    /** O arquivo começa com o magic do XBE ("XBEH")? Só os 4 bytes, para o lançamento. */
    fun temMagicXbe(context: Context, uri: Uri): Boolean = try {
      context.contentResolver.openInputStream(uri)?.use { input ->
        val magic = ByteArray(4)
        var lidos = 0
        while (lidos < 4) {
          val n = input.read(magic, lidos, 4 - lidos)
          if (n <= 0) break
          lidos += n
        }
        lidos == 4 && String(magic, Charsets.US_ASCII) == "XBEH"
      } ?: false
    } catch (_: Exception) {
      false
    }

    /**
     * O certificado a partir dos cabeçalhos do XBE (base em 0x104, endereço
     * do certificado em 0x118): Title ID em +8, título (40 caracteres
     * UTF-16) em +0x0C, regiões em +0xA0, versão em +0xAC. Null sem
     * certificado dentro dos cabeçalhos. Puro: testável sobre bytes.
     */
    internal fun parseCertificado(headers: ByteBuffer, base: Long): CertificadoXbe? {
      if (headers.limit() < 0x178) return null
      val off = (headers.getInt(0x118).toLong() and MASK) - base
      if (off < 0 || off + 0xB0 > headers.limit()) return null
      val c = off.toInt()
      val chars = CharArray(40) { headers.getChar(c + 0x0C + it * 2) }
      return CertificadoXbe(
        titulo = String(chars).substringBefore('\u0000').trim().ifEmpty { null },
        titleId = headers.getInt(c + 8).toLong() and MASK,
        versao = headers.getInt(c + 0xAC).toLong() and MASK,
        regioes = headers.getInt(c + 0xA0) and 0x7,
      )
    }

    /**
     * O certificado a partir dos bytes iniciais de um XBE solto (magic e
     * tamanho dos cabeçalhos conferidos), ou null se não for um XBE. Puro.
     */
    internal fun parseXbeSolto(bytes: ByteArray): CertificadoXbe? {
      if (bytes.size < 0x178) return null
      val headers = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
      if (headers.getInt(0) != XBE_MAGIC) return null
      val size = headers.getInt(0x108).toLong() and MASK
      if (size < 0x178 || size > bytes.size) return null
      val base = headers.getInt(0x104).toLong() and MASK
      val recortado = ByteBuffer.wrap(bytes, 0, size.toInt()).order(ByteOrder.LITTLE_ENDIAN)
      return parseCertificado(recortado, base)
    }

    /** The game partition's offset in an image (null: not an Xbox disc). */
    fun partitionOf(ch: FileChannel): Long? = PARTITIONS.firstOrNull { isVolume(ch, it) }

    private fun isVolume(ch: FileChannel, partition: Long): Boolean {
      val b = readAt(ch, partition + VOLUME, MAGIC.length) ?: return false
      return String(ByteArray(MAGIC.length).also { b.get(it) }, Charsets.US_ASCII) == MAGIC
    }

    private fun readAt(ch: FileChannel, pos: Long, n: Int): ByteBuffer? {
      if (n <= 0) return null
      val buf = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
      var at = pos
      while (buf.hasRemaining()) {
        val got = ch.read(buf, at)
        if (got <= 0) return null
        at += got
      }
      buf.flip()
      return buf
    }

    /** The start sector of a root-directory entry (an XDVDFS binary tree). */
    private fun findEntry(dir: ByteBuffer, target: String): Long? {
      val wanted = target.lowercase(Locale.ROOT)
      val capacity = dir.capacity()

      fun search(offset: Int, depth: Int): Long? {
        if (depth > 64 || offset < 0 || offset + 14 > capacity) return null
        val left = dir.getShort(offset).toInt() and 0xFFFF
        val right = dir.getShort(offset + 2).toInt() and 0xFFFF
        val sector = dir.getInt(offset + 4).toLong() and MASK
        val nameLen = dir.get(offset + 13).toInt() and 0xFF
        if (offset + 14 + nameLen > capacity) return null
        val name = ByteArray(nameLen) { dir.get(offset + 14 + it) }
        if (String(name, Charsets.US_ASCII).lowercase(Locale.ROOT) == wanted) return sector
        if (left != 0 && left != 0xFFFF) search(left * 4, depth + 1)?.let { return it }
        if (right != 0 && right != 0xFFFF) search(right * 4, depth + 1)?.let { return it }
        return null
      }
      return search(0, 0)
    }
  }
}
