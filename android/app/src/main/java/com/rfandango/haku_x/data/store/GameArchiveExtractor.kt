package com.rfandango.haku_x.data.store

import com.github.junrar.Archive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.Locale
import java.util.zip.ZipFile

/** Lançada quando o usuário cancela/pausa durante a extração. */
internal class ExtractionCancelledException : IOException("Extração interrompida pelo usuário.")

/**
 * Extracts downloaded game archives into a private staging directory.
 * Only the extracted game image is later exposed through the user's SAF folder.
 *
 * A extração é cooperativa: [shouldContinue] é consultado a cada bloco
 * gravado (inclusive no RAR, via stream que conta bytes), então cancelar
 * ou pausar interrompe de verdade em vez de esperar o arquivo inteiro.
 * Leitura que retorna 0 bytes repetidamente é erro, nunca loop infinito:
 * cada entrada tem teto pelo tamanho declarado quando ele é conhecido.
 */
internal object GameArchiveExtractor {
  private val gameExtensions = setOf("iso", "xiso", "cso", "cci")

  fun extract(
    archive: File,
    destination: File,
    shouldContinue: () -> Boolean = { true },
    onProgress: (extractedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
  ) {
    check(destination.mkdirs() || destination.isDirectory) { "Não foi possível criar a pasta temporária de extração." }
    when (archive.extension.lowercase(Locale.ROOT)) {
      "zip" -> extractZip(archive, destination, shouldContinue, onProgress)
      "rar" -> extractRar(archive, destination, shouldContinue, onProgress)
      "7z" -> extractSevenZip(archive, destination, shouldContinue, onProgress)
      else -> error("Formato de arquivo compactado não suportado.")
    }
    val images = destination.walkTopDown().filter { file ->
      file.isFile && file.extension.lowercase(Locale.ROOT) in gameExtensions
    }.toList()
    check(images.isNotEmpty()) {
      "O arquivo foi extraído, mas não contém uma imagem de jogo compatível (.ISO, .XISO, .CSO ou .CCI)."
    }
    // Extensão não prova nada: um ISO zerado/corrompido entrava na
    // biblioteca como "concluído" e só falhava ao iniciar ("não é um
    // jogo de Xbox", log 2026-12-24). Validar o volume aqui, igual ao
    // núcleo, e recusar com mensagem clara em vez de entregar quebrado.
    check(images.any { isValidXboxImage(it) }) {
      "O arquivo foi extraído, mas a imagem não é um jogo de Xbox válido " +
        "(volume XDVDFS não encontrado). Apague o jogo e baixe novamente."
    }
  }

  private fun checkContinue(shouldContinue: () -> Boolean) {
    if (!shouldContinue()) throw ExtractionCancelledException()
  }

  /** Copia uma entrada com teto de bytes e detecção de leitura travada. */
  private fun copyEntry(
    read: (ByteArray) -> Int,
    output: OutputStream,
    declaredSize: Long,
    shouldContinue: () -> Boolean,
    onBytes: (Long) -> Unit,
  ) {
    val buffer = ByteArray(128 * 1024)
    var written = 0L
    var zeroReads = 0
    while (declaredSize < 0L || written < declaredSize) {
      checkContinue(shouldContinue)
      val wanted = if (declaredSize >= 0L) minOf(buffer.size.toLong(), declaredSize - written).toInt() else buffer.size
      // Ler e gravar o MESMO array. Antes lia para buffer.copyOf(wanted)
      // (cópia descartada) e gravava o buffer original, nunca preenchido:
      // no 7z o ISO extraído saía zerado com o tamanho exato e o núcleo
      // recusava com "no XDVDFS volume found" (log 2026-12-24). No ZIP
      // funcionava porque input.read(buffer) gravava no array certo.
      val chunk = if (wanted == buffer.size) buffer else ByteArray(wanted)
      val count = read(chunk)
      if (count < 0) break
      if (count == 0) {
        // Leitura que não avança: algumas bibliotecas devolvem 0 em
        // arquivo corrompido/truncado e o loop antigo girava para sempre.
        if (++zeroReads >= 8) throw IOException("A extração parou de avançar; o arquivo compactado pode estar corrompido.")
        continue
      }
      zeroReads = 0
      output.write(chunk, 0, count)
      written += count
      onBytes(count.toLong())
    }
    if (declaredSize >= 0L && written < declaredSize) {
      throw IOException("O arquivo compactado terminou antes do esperado; ele pode estar corrompido.")
    }
  }

  private fun extractZip(
    archive: File,
    destination: File,
    shouldContinue: () -> Boolean,
    onProgress: (Long, Long) -> Unit,
  ) {
    ZipFile(archive).use { zip ->
      val entries = zip.entries().toList()
      val total = entries.filter { !it.isDirectory }.sumOf { it.size.coerceAtLeast(0L) }
      var extracted = 0L
      onProgress(0L, total)
      for (entry in entries) {
        checkContinue(shouldContinue)
        val output = safeOutput(destination, entry.name)
        if (entry.isDirectory) {
          check(output.mkdirs() || output.isDirectory) { "Não foi possível criar uma pasta extraída." }
        } else {
          output.parentFile?.let { check(it.mkdirs() || it.isDirectory) }
          zip.getInputStream(entry).use { input ->
            FileOutputStream(output).use { stream ->
              copyEntry({ buffer -> input.read(buffer) }, stream, entry.size, shouldContinue) { count ->
                extracted += count
                onProgress(extracted, total)
              }
            }
          }
        }
      }
    }
  }

  private fun extractSevenZip(
    archive: File,
    destination: File,
    shouldContinue: () -> Boolean,
    onProgress: (Long, Long) -> Unit,
  ) {
    SevenZFile(archive).use { seven ->
      val total = runCatching { seven.entries.sumOf { if (it.isDirectory) 0L else it.size.coerceAtLeast(0L) } }
        .getOrDefault(-1L)
      var extracted = 0L
      onProgress(0L, total)
      while (true) {
        checkContinue(shouldContinue)
        val entry = seven.nextEntry ?: break
        val output = safeOutput(destination, entry.name)
        if (entry.isDirectory) {
          check(output.mkdirs() || output.isDirectory) { "Não foi possível criar uma pasta extraída." }
        } else {
          output.parentFile?.let { check(it.mkdirs() || it.isDirectory) }
          FileOutputStream(output).use { stream ->
            copyEntry({ buffer -> seven.read(buffer) }, stream, entry.size, shouldContinue) { count ->
              extracted += count
              onProgress(extracted, total)
            }
          }
        }
      }
    }
  }

  private fun extractRar(
    archive: File,
    destination: File,
    shouldContinue: () -> Boolean,
    onProgress: (Long, Long) -> Unit,
  ) {
    Archive(archive).use { rar ->
      val headers = rar.fileHeaders
      val total = headers.filter { !it.isDirectory }.sumOf { it.fullUnpackSize.coerceAtLeast(0L) }
      var extracted = 0L
      onProgress(0L, total)
      for (header in headers) {
        checkContinue(shouldContinue)
        val output = safeOutput(destination, header.fileName)
        if (header.isDirectory) {
          check(output.mkdirs() || output.isDirectory) { "Não foi possível criar uma pasta extraída." }
        } else {
          output.parentFile?.let { check(it.mkdirs() || it.isDirectory) }
          FileOutputStream(output).use { fileStream ->
            // O Junrar grava na stream: contar bytes aqui dá progresso e
            // cancelamento cooperativo também no RAR.
            val counting = object : OutputStream() {
              override fun write(b: Int) {
                checkContinue(shouldContinue)
                fileStream.write(b)
                extracted++
                onProgress(extracted, total)
              }
              override fun write(b: ByteArray, off: Int, len: Int) {
                checkContinue(shouldContinue)
                fileStream.write(b, off, len)
                extracted += len
                onProgress(extracted, total)
              }
              override fun flush() = fileStream.flush()
            }
            rar.extractFile(header, counting)
          }
        }
      }
    }
  }

  private fun safeOutput(root: File, entryName: String): File {
    val normalized = entryName.replace('\\', '/').trim()
    require(normalized.isNotBlank() && !normalized.startsWith('/')) { "O arquivo compactado contém um caminho inválido." }
    val target = File(root, normalized).canonicalFile
    val rootPath = root.canonicalFile.path + File.separator
    require(target.path.startsWith(rootPath)) { "O arquivo compactado tentou gravar fora da pasta de extração." }
    return target
  }

  /**
   * A imagem é um disco Xbox de verdade? Mesmo critério do núcleo
   * (xdvdfs.c): magic do descritor de volume XDVDFS no início e no fim
   * do setor 32 de alguma partição conhecida; CSO/CCI pelo cabeçalho.
   */
  internal fun isValidXboxImage(file: File): Boolean = runCatching {
    RandomAccessFile(file, "r").use { raf ->
      when (file.extension.lowercase(Locale.ROOT)) {
        "cso" -> raf.length() >= 24 && readAscii(raf, 0L, 4) == "CISO"
        "cci" -> raf.length() >= 32 && readAscii(raf, 0L, 4) == "CCIM"
        "iso", "xiso" -> PARTITION_OFFSETS.any { partition ->
          val descriptor = partition + VOLUME_DESCRIPTOR
          raf.length() >= descriptor + SECTOR &&
            readAscii(raf, descriptor, MAGIC.length) == MAGIC &&
            readAscii(raf, descriptor + SECTOR - MAGIC.length, MAGIC.length) == MAGIC
        }
        else -> false
      }
    }
  }.getOrDefault(false)

  private fun readAscii(raf: RandomAccessFile, offset: Long, length: Int): String {
    val bytes = ByteArray(length)
    raf.seek(offset)
    raf.readFully(bytes)
    return String(bytes, Charsets.US_ASCII)
  }

  private const val MAGIC = "MICROSOFT*XBOX*MEDIA"
  private const val SECTOR = 2048L
  private const val VOLUME_DESCRIPTOR = 32L * SECTOR
  private val PARTITION_OFFSETS = longArrayOf(0L, 0x18300000L, 0xFD90000L, 0x2080000L)
}
