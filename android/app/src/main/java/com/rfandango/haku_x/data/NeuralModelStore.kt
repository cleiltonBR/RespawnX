package com.rfandango.haku_x.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Import/removal of the user-supplied neural model. HakuX never bundles,
 * downloads or extracts a model: the file is the user's own, copied into
 * private storage after validation, and the previous model is only
 * replaced once the new one proves loadable.
 *
 * Accepted: an .onnx graph matching the NeuralMath contract (executed by
 * NeuralEngine), a .zip QNN/OpenDLSS-NR bundle (validated and kept, with a
 * clear notice that direct bundle execution is not wired yet), or the
 * user's own nvngx_dlssnr.dll (validated by name/MZ header/size, kept in
 * private storage and recognised in the status — never extracted,
 * converted or executed in this prototype).
 */
object NeuralModelStore {
  private const val TAG = "HakuXNeural"
  private const val MAX_BYTES = 768L * 1024 * 1024

  data class Imported(val file: File, val info: String, val executable: Boolean)

  private fun dir(context: Context): File = File(context.filesDir, "neural").apply { mkdirs() }

  fun displayName(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
      if (cursor.moveToFirst()) cursor.getString(0)?.let { return it }
    }
    return uri.lastPathSegment ?: "modelo"
  }

  /** Copies, validates and installs the picked file. Throws with a PT-BR reason. */
  fun import(context: Context, uri: Uri): Imported {
    val name = displayName(context, uri)
    val lower = name.lowercase()
    val isZip = lower.endsWith(".zip")
    val isOnnx = lower.endsWith(".onnx")
    val isDll = lower.endsWith(".dll")
    if (!isZip && !isOnnx && !isDll) {
      throw IllegalArgumentException(
        "Arquivo não reconhecido: \"$name\". Importe o modelo em .onnx, " +
          "o bundle .zip do QNN/OpenDLSS-NR ou a DLL nvngx_dlssnr.dll."
      )
    }
    if (isDll && lower != "nvngx_dlssnr.dll") {
      throw IllegalArgumentException(
        "DLL não reconhecida: \"$name\". A DLL esperada é nvngx_dlssnr.dll " +
          "(renderização neural do DLSS 5, de uma instalação sua)."
      )
    }
    val folder = dir(context)
    val incoming = File(folder, "importando.tmp")
    incoming.delete()
    val digest = MessageDigest.getInstance("SHA-256")
    var total = 0L
    try {
      val input = context.contentResolver.openInputStream(uri)
        ?: throw IllegalArgumentException("Não foi possível abrir o arquivo escolhido.")
      input.use { stream ->
        incoming.outputStream().use { out ->
          val buffer = ByteArray(256 * 1024)
          while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_BYTES) {
              throw IllegalArgumentException("O modelo passa de ${MAX_BYTES / (1024 * 1024)} MB — arquivo recusado.")
            }
            digest.update(buffer, 0, read)
            out.write(buffer, 0, read)
          }
        }
      }
      if (total == 0L) throw IllegalArgumentException("O arquivo escolhido está vazio.")
      val sha = digest.digest().joinToString("") { "%02x".format(it) }.take(12)
      val sizeMb = "%.1f".format(total / (1024.0 * 1024.0))

      val info: String
      val executable: Boolean
      if (isDll) {
        info = validateDll(incoming, name, total, sizeMb, sha)
        executable = false
      } else if (isZip) {
        info = validateBundle(incoming, name, sizeMb, sha)
        executable = false
      } else {
        val contract = NeuralEngine.probe(context, incoming, File(context.cacheDir, "neural"))
        info = "$name · $sizeMb MB · ${contract.label} · sha256 $sha…"
        executable = true
      }

      val target = File(folder, when {
        isDll -> "nvngx_dlssnr.dll"
        isZip -> "modelo-bundle.zip"
        else -> "modelo.onnx"
      })
      val previous = File(folder, "modelo-anterior.tmp")
      previous.delete()
      if (target.exists()) target.renameTo(previous)
      if (!incoming.renameTo(target)) {
        previous.renameTo(target)
        throw IllegalStateException("Não foi possível guardar o modelo importado.")
      }
      previous.delete()
      val prefs = AppPrefs(context)
      if (isDll) {
        // The DLL is kept alongside any .onnx: recognised, never executed.
        prefs.neuralDllPath = target.absolutePath
        prefs.neuralDllInfo = info
        prefs.neuralStatus =
          "DLL do DLSS 5 reconhecida e guardada nos dados privados, mas a conversão " +
            "para execução ainda não está ligada — nada foi extraído dela. Use um " +
            "modelo embutido ou importe um .onnx para testar agora."
      } else {
        // Drop the other executable kind so exactly one model is installed.
        File(folder, if (isZip) "modelo.onnx" else "modelo-bundle.zip").delete()
        prefs.neuralModelPath = target.absolutePath
        prefs.neuralModelInfo = info
        prefs.neuralStatus = if (executable) {
          "Modelo importado e validado. Rode o benchmark ou ligue a opção e abra um jogo."
        } else {
          "Bundle importado e validado, mas o runtime direto de bundle ainda não está ligado — " +
            "importe o modelo em .onnx para executar neste protótipo."
        }
      }
      Log.i(TAG, "NEURAL modelo importado executavel=$executable info=$info")
      return Imported(target, info, executable)
    } finally {
      incoming.delete()
    }
  }

  private fun validateBundle(file: File, name: String, sizeMb: String, sha: String): String {
    val entries = mutableListOf<String>()
    ZipFile(file).use { zip ->
      val enumeration = zip.entries()
      while (enumeration.hasMoreElements()) entries += enumeration.nextElement().name
    }
    val hasManifest = entries.any { it.endsWith("manifest.json") }
    val hasContext = entries.any { it.endsWith("context.bin") }
    val hasStages = entries.any { it.contains("stage") && it.endsWith(".bin") }
    if (!hasManifest && !hasContext) {
      throw IllegalArgumentException(
        "O .zip não parece um bundle neural (sem manifest.json nem context.bin). " +
          "Importe o .onnx do modelo ou o bundle gerado para a NPU."
      )
    }
    val kind = when {
      hasContext -> "bundle QNN (context.bin)"
      hasStages -> "bundle OpenDLSS-NR (manifest + stages)"
      else -> "bundle com manifest"
    }
    return "$name · $sizeMb MB · $kind · ${entries.size} arquivos · sha256 $sha…"
  }

  /**
   * Validates the user's DLSS 5 DLL by name (checked by the caller), MZ
   * header and plausible size, and reads its FileVersion string when the
   * version resource carries one. The file is only recognised and kept:
   * nothing is extracted, converted or executed from it.
   */
  private fun validateDll(file: File, name: String, total: Long, sizeMb: String, sha: String): String {
    if (total < 10L * 1024 * 1024) {
      throw IllegalArgumentException(
        "A DLL tem só $sizeMb MB — pequena demais para ser a nvngx_dlssnr.dll " +
          "(o arquivo real passa de 100 MB). Confira se escolheu o arquivo certo."
      )
    }
    val head = ByteArray(2)
    file.inputStream().use { it.read(head) }
    if (head[0] != 'M'.code.toByte() || head[1] != 'Z'.code.toByte()) {
      throw IllegalArgumentException(
        "O arquivo não é uma DLL do Windows válida (sem cabeçalho MZ). " +
          "Importe a nvngx_dlssnr.dll de uma instalação sua."
      )
    }
    val version = readFileVersion(file)
    val versionPart = if (version != null) " · versão $version" else ""
    return "$name · $sizeMb MB$versionPart · sha256 $sha…"
  }

  /** Best-effort FileVersion from the PE version resource (UTF-16LE strings). */
  internal fun readFileVersion(file: File): String? {
    val bytes = file.readBytes()
    val marker = "FileVersion".toByteArray(Charsets.UTF_16LE)
    var index = -1
    outer@ for (i in 0..bytes.size - marker.size) {
      for (j in marker.indices) if (bytes[i + j] != marker[j]) continue@outer
      index = i
      break
    }
    if (index < 0) return null
    var pos = index + marker.size
    // Skip padding/nulls, then read the UTF-16LE value string.
    while (pos + 1 < bytes.size && bytes[pos] == 0.toByte() && bytes[pos + 1] == 0.toByte()) pos += 2
    val chars = StringBuilder()
    while (pos + 1 < bytes.size) {
      val code = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
      if (code == 0) break
      chars.append(code.toChar())
      pos += 2
      if (chars.length > 32) break
    }
    val version = chars.toString().trim()
    return version.takeIf { it.matches(Regex("[0-9]+(\\.[0-9]+){1,3}")) }
  }

  fun remove(context: Context) {
    val prefs = AppPrefs(context)
    listOf("modelo.onnx", "modelo-bundle.zip", "nvngx_dlssnr.dll")
      .forEach { File(dir(context), it).delete() }
    // Derived QNN context cache goes too: it was compiled from the
    // imported model and must not outlive its removal.
    File(context.filesDir, "neural/qnn-context").deleteRecursively()
    prefs.neuralModelPath = ""
    prefs.neuralModelInfo = ""
    prefs.neuralDllPath = ""
    prefs.neuralDllInfo = ""
    prefs.neuralStatus = "Nenhum arquivo importado. Os modelos embutidos continuam disponíveis."
    Log.i(TAG, "NEURAL modelo removido")
  }
}
