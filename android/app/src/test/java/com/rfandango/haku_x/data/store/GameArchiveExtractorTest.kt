package com.rfandango.haku_x.data.store

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Regressão 2026-12-24: jogo da loja em .7z extraía um ISO zerado com o
 * tamanho exato (copyEntry lia para uma cópia descartada do buffer e
 * gravava o original), a biblioteca listava e o núcleo recusava com
 * "no XDVDFS volume found" ("não é um jogo de Xbox").
 */
class GameArchiveExtractorTest {

  /** ISO sintética mínima: magic do descritor XDVDFS no setor 32. */
  private fun fakeXboxIso(): ByteArray {
    val iso = ByteArray(0x12000) { (it % 251).toByte() }
    val magic = "MICROSOFT*XBOX*MEDIA".toByteArray(Charsets.US_ASCII)
    magic.copyInto(iso, 0x10000)
    magic.copyInto(iso, 0x10000 + 2048 - magic.size)
    return iso
  }

  private fun tempDir(): File = Files.createTempDirectory("extractor-test").toFile()

  @Test
  fun sevenZipExtractsExactBytes() {
    val iso = fakeXboxIso()
    val dir = tempDir()
    val archive = File(dir, "jogo.7z")
    SevenZOutputFile(archive).use { seven ->
      val entry = SevenZArchiveEntry().apply {
        name = "Jogo.iso"
        size = iso.size.toLong()
      }
      seven.putArchiveEntry(entry)
      seven.write(iso)
      seven.closeArchiveEntry()
    }
    val out = File(dir, "out")
    GameArchiveExtractor.extract(archive, out)
    assertArrayEquals(iso, File(out, "Jogo.iso").readBytes())
  }

  @Test
  fun zipExtractsExactBytes() {
    val iso = fakeXboxIso()
    val dir = tempDir()
    val archive = File(dir, "jogo.zip")
    ZipOutputStream(archive.outputStream()).use { zip ->
      zip.putNextEntry(ZipEntry("Jogo.iso"))
      zip.write(iso)
      zip.closeEntry()
    }
    val out = File(dir, "out")
    GameArchiveExtractor.extract(archive, out)
    assertArrayEquals(iso, File(out, "Jogo.iso").readBytes())
  }

  @Test
  fun zeroedIsoIsRefusedInsteadOfDelivered() {
    val dir = tempDir()
    val archive = File(dir, "jogo.7z")
    val zeroed = ByteArray(0x12000)
    SevenZOutputFile(archive).use { seven ->
      val entry = SevenZArchiveEntry().apply {
        name = "Jogo.iso"
        size = zeroed.size.toLong()
      }
      seven.putArchiveEntry(entry)
      seven.write(zeroed)
      seven.closeArchiveEntry()
    }
    val error = assertThrows(IllegalStateException::class.java) {
      GameArchiveExtractor.extract(archive, File(dir, "out"))
    }
    assertTrue(error.message!!.contains("não é um jogo de Xbox válido"))
  }

  /** Sink em memória para provar o caminho direto (sem pasta temporária). */
  private class MemorySink : GameArchiveExtractor.EntrySink {
    val files = mutableMapOf<String, ByteArrayOutputStream>()
    override fun makeDirectory(relativePath: String) {}
    override fun openFile(relativePath: String): OutputStream =
      ByteArrayOutputStream().also { files[relativePath] = it }
  }

  @Test
  fun sevenZipChannelExtractsExactBytesToSink() {
    // Fase 1: abrir o .7z no lugar por canal seekável (pasta SAF) e
    // gravar direto no destino, sem cópia para o cache.
    val iso = fakeXboxIso()
    val dir = tempDir()
    val archive = File(dir, "jogo.7z")
    SevenZOutputFile(archive).use { seven ->
      val entry = SevenZArchiveEntry().apply {
        name = "Jogo.iso"
        size = iso.size.toLong()
      }
      seven.putArchiveEntry(entry)
      seven.write(iso)
      seven.closeArchiveEntry()
    }
    val sink = MemorySink()
    FileChannel.open(archive.toPath(), StandardOpenOption.READ).use { channel ->
      val entries = GameArchiveExtractor.extractChannelToSink(channel, "7z", sink)
      assertTrue(entries.single().bytes == iso.size.toLong())
    }
    assertArrayEquals(iso, sink.files.getValue("Jogo.iso").toByteArray())
  }

  @Test
  fun zipChannelExtractsExactBytesToSink() {
    val iso = fakeXboxIso()
    val dir = tempDir()
    val archive = File(dir, "jogo.zip")
    ZipOutputStream(archive.outputStream()).use { zip ->
      zip.putNextEntry(ZipEntry("pasta/Jogo.iso"))
      zip.write(iso)
      zip.closeEntry()
    }
    val sink = MemorySink()
    FileChannel.open(archive.toPath(), StandardOpenOption.READ).use { channel ->
      GameArchiveExtractor.extractChannelToSink(channel, "zip", sink)
    }
    assertArrayEquals(iso, sink.files.getValue("pasta/Jogo.iso").toByteArray())
  }

  @Test
  fun traversalEntryIsRefused() {
    assertThrows(IllegalArgumentException::class.java) {
      GameArchiveExtractor.safeRelativePath("../fora.iso")
    }
    assertThrows(IllegalArgumentException::class.java) {
      GameArchiveExtractor.safeRelativePath("/absoluto.iso")
    }
  }
}
