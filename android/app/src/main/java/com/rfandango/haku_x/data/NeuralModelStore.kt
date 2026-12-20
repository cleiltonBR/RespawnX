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
 * NeuralEngine), or a .zip QNN/OpenDLSS-NR bundle (validated and kept,
 * with a clear notice that direct bundle execution is not wired yet).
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
    if (!isZip && !isOnnx) {
      throw IllegalArgumentException(
        "Arquivo não reconhecido: \"$name\". Importe o modelo em .onnx " +
          "(ou o bundle .zip do QNN/OpenDLSS-NR)."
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
      if (isZip) {
        info = validateBundle(incoming, name, sizeMb, sha)
        executable = false
      } else {
        val contract = NeuralEngine.probe(incoming, File(context.cacheDir, "neural"))
        info = "$name · $sizeMb MB · ${contract.label} · sha256 $sha…"
        executable = true
      }

      val target = File(folder, if (isZip) "modelo-bundle.zip" else "modelo.onnx")
      val previous = File(folder, "modelo-anterior.tmp")
      previous.delete()
      if (target.exists()) target.renameTo(previous)
      if (!incoming.renameTo(target)) {
        previous.renameTo(target)
        throw IllegalStateException("Não foi possível guardar o modelo importado.")
      }
      previous.delete()
      // Drop the other kind so exactly one model is ever installed.
      File(folder, if (isZip) "modelo.onnx" else "modelo-bundle.zip").delete()

      val prefs = AppPrefs(context)
      prefs.neuralModelPath = target.absolutePath
      prefs.neuralModelInfo = info
      prefs.neuralStatus = if (executable) {
        "Modelo importado e validado. Rode o benchmark ou ligue a opção e abra um jogo."
      } else {
        "Bundle importado e validado, mas o runtime direto de bundle ainda não está ligado — " +
          "importe o modelo em .onnx para executar neste protótipo."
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

  fun remove(context: Context) {
    val prefs = AppPrefs(context)
    listOf("modelo.onnx", "modelo-bundle.zip").forEach { File(dir(context), it).delete() }
    prefs.neuralModelPath = ""
    prefs.neuralModelInfo = ""
    prefs.neuralStatus = "Nenhum modelo importado."
    Log.i(TAG, "NEURAL modelo removido")
  }
}
