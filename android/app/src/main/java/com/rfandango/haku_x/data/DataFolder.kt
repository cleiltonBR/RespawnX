package com.rfandango.haku_x.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.Log
import java.io.File

/**
 * Pasta de dados livre, fora de Android/data (pedido do Cleilton): a pessoa
 * escolhe onde saves, save states, mods, configurações, dump de texturas,
 * texturas personalizadas (Custom Textures, fora da pasta do dump),
 * shaders, drivers, logs e jogos ficam, acessível no gerenciador de arquivos.
 * Sem pasta escolhida (ou sem a permissão), tudo continua no filesDir privado.
 */
object DataFolder {
  private const val PREF = "data_folder_path"
  val SUBDIRS = listOf("saves", "save-states", "mods", "configurações", "dump-texturas", "Custom Textures", "shaders", "drivers", "logs", "jogos")

  /** Espelho das texturas personalizadas: pasta própria na raiz, nunca dentro do dump. */
  private const val CUSTOM_TEXTURES_DIR = "Custom Textures"
  private const val LEGACY_CUSTOM_TEXTURES_DIR = "dump-texturas/personalizadas"
  @Volatile private var legacyCustomTexturesCheckedFor: String? = null

  /** Nome interno -> pasta visível na raiz escolhida. */
  private val MAP = mapOf(
    "native/hdd" to "saves", "native/states" to "save-states", "native" to "saves",
    "mods" to "mods", "downloaded_mods" to "mods/baixados", "user_mods" to "mods/importados",
    "texture-dumps" to "dump-texturas", "custom-textures" to CUSTOM_TEXTURES_DIR,
    "reshade-shaders" to "shaders", "gpu_drivers" to "drivers/pacotes",
    "logs" to "logs", "lsfg" to "configurações/lsfg", "console" to "configurações/console",
  )

  fun hasAllFilesAccess(): Boolean =
    Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

  fun permissionIntent(context: Context): Intent =
    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName))

  fun rootPath(context: Context): String? =
    context.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE).getString(PREF, null)

  fun root(context: Context): File? {
    val p = rootPath(context) ?: return null
    if (!hasAllFilesAccess()) return null
    return File(p).takeIf { it.isDirectory || it.mkdirs() }
  }

  fun defaultRoot(): File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "RespawnX")

  /**
   * Converte a pasta escolhida no gerenciador de arquivos do sistema
   * (OpenDocumentTree, onde a pessoa pode criar uma pasta nova ou escolher
   * qualquer existente) no caminho real correspondente. Com a permissão de
   * acesso a todos os arquivos, o núcleo usa esse caminho direto.
   */
  fun fileFromTreeUri(uri: Uri): File? {
    val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
    val parts = docId.split(":", limit = 2)
    val volume = parts[0]
    val rel = parts.getOrElse(1) { "" }
    val base = if (volume.equals("primary", true)) Environment.getExternalStorageDirectory()
               else File("/storage", volume)
    return if (rel.isEmpty()) base else File(base, rel)
  }

  /** Arquivo/pasta interna resolvida na pasta livre, ou no filesDir privado. */
  fun file(context: Context, internal: String): File {
    val r = root(context) ?: return File(context.filesDir, internal)
    if (internal == "custom-textures" || internal.startsWith("custom-textures/")) {
      migrateLegacyCustomTextures(r)
    }
    val head = MAP.keys.filter { internal == it || internal.startsWith("$it/") }.maxByOrNull { it.length }
    return if (head == null) File(r, "configurações/$internal")
    else File(r, MAP[head] + internal.removePrefix(head))
  }

  fun createStructure(root: File): Boolean {
    if (!root.exists() && !root.mkdirs()) return false
    val created = SUBDIRS.all { File(root, it).mkdirs() || File(root, it).isDirectory }
    if (created) migrateLegacyCustomTextures(root)
    return created
  }

  /**
   * Versões anteriores guardavam o espelho do pacote personalizado em
   * dump-texturas/personalizadas, o que parecia um novo dump do pacote já
   * melhorado. Move esse espelho uma única vez para Custom Textures, na
   * raiz, preservando o conteúdo: renomeia quando dá; se a pasta nova já
   * tiver algo, mescla sem sobrescrever e só apaga da origem o que foi
   * copiado e verificado.
   */
  @Synchronized
  private fun migrateLegacyCustomTextures(root: File) {
    val rootPath = runCatching { root.canonicalPath }.getOrElse { root.absolutePath }
    if (legacyCustomTexturesCheckedFor == rootPath) return
    legacyCustomTexturesCheckedFor = rootPath
    val legacy = File(root, LEGACY_CUSTOM_TEXTURES_DIR)
    if (!legacy.isDirectory) return
    val target = File(root, CUSTOM_TEXTURES_DIR)
    runCatching {
      var moved = 0
      if (!target.exists() && legacy.renameTo(target)) {
        moved = target.walkTopDown().count { it.isFile }
      } else {
        target.mkdirs()
        legacy.listFiles()?.forEach { child ->
          val dst = File(target, child.name)
          when {
            !dst.exists() && child.renameTo(dst) -> moved++
            !dst.exists() -> {
              copyVerified(child, dst)
              if (child.deleteRecursively()) moved++
            }
            // Já existe na pasta nova (espelho mais recente): a cópia antiga
            // dentro do dump é descartada para o dump ficar só com originais.
            child.deleteRecursively() -> moved++
          }
        }
        if (legacy.listFiles().isNullOrEmpty()) legacy.delete()
      }
      Log.i("DataFolder", "CUSTOMTEX_MIRROR moved legacy=${legacy.absolutePath} to=${target.absolutePath} entries=$moved")
    }.onFailure {
      Log.e("DataFolder", "CUSTOMTEX_MIRROR legacy move failed from=${legacy.absolutePath} to=${target.absolutePath}", it)
    }
  }

  /**
   * Migração segura: copia cada pasta conhecida, verifica o total de bytes e
   * só então grava a nova raiz. A origem privada é mantida (nada é apagado).
   */
  fun migrateTo(context: Context, newRoot: File, onProgress: (String) -> Unit = {}): Result<Unit> = runCatching {
    check(hasAllFilesAccess()) { "Permissão de acesso a todos os arquivos não concedida." }
    check(createStructure(newRoot)) { "Não foi possível criar a estrutura em ${newRoot.absolutePath}" }
    for ((internal, visible) in MAP) {
      if (internal == "native") continue
      val src = file(context, internal)
      if (!src.exists()) continue
      if (src.canonicalPath == File(newRoot, visible).canonicalPath) continue
      onProgress(visible)
      val dst = File(newRoot, visible)
      copyVerified(src, dst)
    }
    context.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE).edit()
      .putString(PREF, newRoot.absolutePath).apply()
  }

  /** Volta aos dados privados do sistema, migrando de volta com a mesma cópia verificada. */
  fun migrateToPrivate(context: Context, onProgress: (String) -> Unit = {}): Result<Unit> = runCatching {
    val r = root(context)
    if (r != null) {
      for ((internal, visible) in MAP) {
        if (internal == "native") continue
        val src = File(r, visible)
        if (!src.exists()) continue
        val dst = File(context.filesDir, internal)
        if (src.canonicalPath == dst.canonicalPath) continue
        onProgress(visible)
        copyVerified(src, dst)
      }
    }
    context.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE).edit().remove(PREF).apply()
  }

  private fun copyVerified(src: File, dst: File) {
    if (src.isDirectory) {
      dst.mkdirs()
      src.listFiles()?.forEach { copyVerified(it, File(dst, it.name)) }
    } else {
      dst.parentFile?.mkdirs()
      if (!dst.isFile || dst.length() != src.length() || dst.lastModified() < src.lastModified()) {
        src.copyTo(dst, overwrite = true)
        dst.setLastModified(src.lastModified())
      }
      check(dst.length() == src.length()) { "Cópia incompleta: ${src.name}" }
    }
  }
}
