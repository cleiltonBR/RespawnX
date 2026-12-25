package com.rfandango.haku_x.data.store

import android.content.Context
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.rfandango.haku_x.data.AppPrefs
import com.rfandango.haku_x.data.Storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

data class ArchiveDownloadOption(
  val name: String,
  val bytes: Long,
  val downloadUrl: String,
  val requestHeaders: Map<String, String> = emptyMap(),
  // User-Agent a usar neste download; null usa o padrão "RespawnX-Store/1.0".
  // Downloads vindos de WebView (ex.: CoolROM) passam o UA do navegador,
  // porque alguns servidores rejeitam UA desconhecido com HTTP 403.
  val userAgent: String? = null,
)

data class ArchiveDownload(
  val identifier: String,
  val title: String,
  val fileName: String,
  val done: Long = 0,
  val total: Long = 0,
  val status: Status = Status.QUEUED,
  val error: String? = null,
  val outputName: String? = null,
  val downloadUrl: String? = null,
) {
  enum class Status { QUEUED, DOWNLOADING, EXTRACTING, PAUSED, COMPLETED, CANCELLED, FAILED }
}

/**
 * Lists downloadable game files from an Archive.org item after checking its
 * declared licence metadata. Files are written into the configured Xbox games
 * folder so GameScanner can discover them after a library refresh.
 */
object ArchiveXboxDownloads {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mutableDownloads = MutableStateFlow<List<ArchiveDownload>>(emptyList())
  val downloads: StateFlow<List<ArchiveDownload>> = mutableDownloads.asStateFlow()
  private val mutableLibraryRefresh = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)
  val libraryRefresh = mutableLibraryRefresh
  private val requests = linkedMapOf<String, ArchiveDownloadOption>()
  private var queueWorker: Job? = null
  private var activeTransfer: Job? = null
  private var activeKey: String? = null
  // Chaves cujo cancelamento do transfer foi pedido por pause(): o catch de
  // CancellationException em downloadOne usa isto para distinguir pausa
  // (item fica PAUSADO, pronto para retomar) de cancelamento (CANCELLED).
  private val pausingKeys = mutableSetOf<String>()
  // Cancelamento pedido pelo usuário: a extração cooperativa consulta
  // este conjunto a cada bloco gravado e aborta de verdade.
  private val cancelRequestedKeys = mutableSetOf<String>()
  private var appContext: Context? = null

  /** Restore interrupted transfers after process recreation; partial files stay in the selected SAF folder. */
  @Synchronized
  fun restore(context: Context) {
    appContext = context.applicationContext
    if (mutableDownloads.value.isNotEmpty()) return
    val saved = context.getSharedPreferences("hakux_store_downloads", Context.MODE_PRIVATE)
      .getString("items", null) ?: return
    try {
      val array = JSONArray(saved)
      val restored = buildList {
        for (index in 0 until array.length()) {
          val row = array.optJSONObject(index) ?: continue
          val statusName = row.optString("status", "FAILED")
          val priorStatus = runCatching { ArchiveDownload.Status.valueOf(statusName) }.getOrDefault(ArchiveDownload.Status.FAILED)
          val url = row.optString("url").takeIf { isAllowedDownloadUrl(it) }
          val identifier = row.optString("identifier")
          val fileName = row.optString("fileName")
          if (identifier.isBlank() || fileName.isBlank() || url == null) continue
          val item = ArchiveDownload(
            identifier = identifier,
            title = row.optString("title", fileName),
            fileName = fileName,
            done = row.optLong("done", 0L),
            total = row.optLong("total", 0L),
            status = when (priorStatus) {
              ArchiveDownload.Status.COMPLETED, ArchiveDownload.Status.PAUSED -> priorStatus
              else -> ArchiveDownload.Status.FAILED
            },
            error = when (priorStatus) {
              ArchiveDownload.Status.COMPLETED -> null
              ArchiveDownload.Status.PAUSED -> "Download pausado. Toque em Continuar download para retomar."
              else -> "Download interrompido. Toque em Continuar download para retomar do ponto salvo."
            },
            outputName = row.optString("outputName").takeIf { it.isNotBlank() },
            downloadUrl = url,
          )
          if (item.status != ArchiveDownload.Status.COMPLETED) {
            val folder = AppPrefs(context).downloadFolderUri?.let { DocumentFile.fromTreeUri(context, it) }
            val partial = folder?.findFile(".${fileName}.partial")
            // Download em partes: o progresso mora nos arquivos .segN;
            // o .partial só recebe o conteúdo na junção final.
            val segmentBytes = folder?.listFiles()
              ?.filter { it.name?.startsWith(".${fileName}.partial.seg") == true }
              ?.sumOf { it.length().coerceAtLeast(0L) } ?: 0L
            val actualBytes = maxOf(partial?.length()?.coerceAtLeast(0L) ?: 0L, segmentBytes)
            add(item.copy(done = actualBytes))
          } else add(item)
          requests[downloadKey(identifier, fileName)] = ArchiveDownloadOption(fileName, item.total, url)
        }
      }
      mutableDownloads.value = restored
    } catch (_: Exception) {
      mutableDownloads.value = emptyList()
    }
  }

  private fun persist() {
    val context = appContext ?: return
    val array = JSONArray()
    mutableDownloads.value.takeLast(40).forEach { item ->
      array.put(JSONObject().apply {
        put("identifier", item.identifier)
        put("title", item.title)
        put("fileName", item.fileName)
        put("done", item.done)
        put("total", item.total)
        put("status", item.status.name)
        put("outputName", item.outputName)
        put("url", item.downloadUrl)
      })
    }
    context.getSharedPreferences("hakux_store_downloads", Context.MODE_PRIVATE)
      .edit().putString("items", array.toString()).apply()
  }

  suspend fun options(identifier: String, targetFileName: String? = null): List<ArchiveDownloadOption> = withContext(Dispatchers.IO) {
    require(identifier.matches(Regex("[A-Za-z0-9._-]{1,120}"))) { "Identificador inválido do Internet Archive." }
    val connection = (URL("https://archive.org/metadata/$identifier").openConnection() as HttpURLConnection).apply {
      connectTimeout = 12_000
      readTimeout = 20_000
      instanceFollowRedirects = true
      setRequestProperty("Accept", "application/json")
      setRequestProperty("User-Agent", "RespawnX-Store/1.0")
    }
    try {
      val status = connection.responseCode
      require(status in 200..299) { "Internet Archive respondeu HTTP $status." }
      val root = JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
      val metadata = root.optJSONObject("metadata") ?: JSONObject()
      val license = sequenceOf("licenseurl", "license_url", "license")
        .map { metadata.optString(it).trim() }
        .firstOrNull { it.isNotBlank() }
        .orEmpty()
      val files = root.optJSONArray("files") ?: JSONArray()
      buildList {
        for (index in 0 until files.length()) {
          val file = files.optJSONObject(index) ?: continue
          val rawName = file.optString("name")
          val name = rawName.substringAfterLast('/').trim()
          val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
          if (extension !in GAME_EXTENSIONS || name.isBlank() || name == "." || name == ".." || name.contains("..")) continue
          if (targetFileName != null && rawName != targetFileName && name != targetFileName) continue
          val size = file.optString("size").toLongOrNull() ?: 0L
          if (size <= 0L) continue
          val encodedId = encodePathSegment(identifier)
          val encodedName = rawName.split('/').joinToString("/") { encodePathSegment(it) }
          add(ArchiveDownloadOption(
            name = name,
            bytes = size,
            downloadUrl = "https://archive.org/download/$encodedId/$encodedName",
          ))
        }
      }.distinctBy { it.name.lowercase(Locale.ROOT) }
    } finally {
      connection.disconnect()
    }
  }

  /** Enqueue a direct file URL detected by the in-app browser. */
  fun enqueueDirect(context: Context, title: String, rawUrl: String, suggestedFileName: String?, totalBytes: Long = 0L, requestHeaders: Map<String, String> = emptyMap(), userAgent: String? = null) {
    require(isAllowedDownloadUrl(rawUrl)) { "Por segurança, só são aceitos downloads HTTP ou HTTPS de hosts públicos." }
    val parsed = URL(rawUrl)
    val candidate = suggestedFileName?.substringAfterLast('/')?.substringAfterLast('\\')
      ?: parsed.path.substringAfterLast('/').takeIf { it.isNotBlank() }
      ?: ""
    val safeName = candidate.substringBefore('?').replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trim('.')
    require(safeName.isNotBlank() && safeName.contains('.')) {
      "O site não informou um nome de arquivo com extensão reconhecível."
    }
    val extension = safeName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    require(extension in GAME_EXTENSIONS) {
      "Tipo não suportado. São aceitos ISO, XISO, CSO, CCI, ZIP, RAR e 7z."
    }
    val identifier = "link-" + java.security.MessageDigest.getInstance("SHA-256")
      .digest(rawUrl.toByteArray(Charsets.UTF_8))
      .take(12).joinToString("") { "%02x".format(it) }
    enqueue(context, identifier, title.ifBlank { safeName.substringBeforeLast('.') },
      ArchiveDownloadOption(safeName, totalBytes.coerceAtLeast(0L), rawUrl, requestHeaders.filterKeys { it.equals("Cookie", true) || it.equals("Referer", true) }, userAgent))
  }

  /** Follows redirects safely; Range headers are retained for resume. */
  private fun openDownloadConnection(
    rawUrl: String,
    offset: Long,
    requestHeaders: Map<String, String>,
    userAgent: String? = null,
    rangeEnd: Long = -1L,
  ): HttpURLConnection {
    var current = URL(rawUrl)
    val originalHost = current.host.lowercase(Locale.ROOT)
    repeat(6) { redirect ->
      require(isAllowedDownloadUrl(current.toString())) { "O servidor redirecionou para um destino não permitido." }
      val connection = (current.openConnection() as HttpURLConnection).apply {
        connectTimeout = 25_000
        readTimeout = 90_000
        instanceFollowRedirects = false
        setRequestProperty("User-Agent", userAgent?.takeIf { it.isNotBlank() } ?: "RespawnX-Store/1.0")
        setRequestProperty("Accept-Encoding", "identity")
        if (rangeEnd >= 0L) setRequestProperty("Range", "bytes=$offset-$rangeEnd")
        else if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
        if (current.host.equals(originalHost, true)) {
          requestHeaders.forEach { (name, value) ->
            if (name.equals("Cookie", true) || name.equals("Referer", true)) setRequestProperty(name, value)
          }
        }
      }
      val status = connection.responseCode
      if (status !in setOf(301, 302, 303, 307, 308)) return connection
      val location = connection.getHeaderField("Location")
      connection.disconnect()
      require(!location.isNullOrBlank() && redirect < 5) { "Redirecionamento inválido ou excessivo no download." }
      current = URL(current, location)
    }
    error("O servidor excedeu o limite de redirecionamentos.")
  }

  private fun isAllowedDownloadUrl(value: String): Boolean {
    val uri = runCatching { android.net.Uri.parse(value) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    if (scheme !in setOf("http", "https")) return false
    if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return false
    if (host.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))) {
      val parts = host.split(".").mapNotNull { it.toIntOrNull() }
      if (parts.size != 4 || parts.any { it !in 0..255 }) return false
      val (a, b) = parts
      if (a == 10 || a == 127 || a == 0 || (a == 169 && b == 254) ||
        (a == 172 && b in 16..31) || (a == 192 && b == 168) || a >= 224) return false
    }
    return true
  }

  // ------------------------------------------------------------------
  // Download em partes (estilo 1DM): várias conexões em paralelo, cada
  // uma baixando um intervalo (Range) do arquivo para um arquivo de
  // parte próprio (".<nome>.partial.segN") na pasta de destino. Arquivos
  // de parte separados em vez de escrita aleatória num único parcial
  // porque a pasta é SAF (DocumentFile): append sequencial é garantido,
  // seek/rw não. No fim as partes são juntadas em ordem no ".partial"
  // e o fluxo existente (renomear/extrair) segue igual.
  //
  // O estado (total + nº de partes) fica nas SharedPreferences e o
  // progresso de cada parte é o tamanho do arquivo dela: pausar, fechar
  // o app ou o processo morrer retoma cada parte do ponto salvo.
  // Sem suporte a Range, arquivo pequeno ou tamanho desconhecido que a
  // sonda não resolve: volta para a conexão única de sempre.
  // ------------------------------------------------------------------

  private data class SegmentState(val total: Long, val count: Int)

  @Synchronized
  private fun loadSegmentState(key: String): SegmentState? {
    val context = appContext ?: return null
    val raw = context.getSharedPreferences("hakux_store_downloads", Context.MODE_PRIVATE)
      .getString("segments", null) ?: return null
    return runCatching {
      val row = JSONObject(raw).optJSONObject(key) ?: return@runCatching null
      SegmentState(row.optLong("total", 0L), row.optInt("count", 0))
    }.getOrNull()?.takeIf { it.total > 0L && it.count in 2..16 }
  }

  @Synchronized
  private fun saveSegmentState(key: String, state: SegmentState?) {
    val context = appContext ?: return
    val prefs = context.getSharedPreferences("hakux_store_downloads", Context.MODE_PRIVATE)
    val root = runCatching { JSONObject(prefs.getString("segments", null) ?: "{}") }
      .getOrDefault(JSONObject())
    if (state == null) root.remove(key)
    else root.put(key, JSONObject().apply {
      put("total", state.total)
      put("count", state.count)
    })
    prefs.edit().putString("segments", root.toString()).apply()
  }

  /**
   * Tenta baixar em partes. Retorna o total de bytes quando conclui (o
   * ".partial" já contém o arquivo inteiro), ou null para o chamador
   * seguir pela conexão única. Erros duros (link expirado, limite do
   * servidor após retentativas) lançam exceção com mensagem em PT-BR e
   * as partes ficam preservadas para retomar.
   */
  private suspend fun trySegmentedDownload(
    app: Context,
    entry: ArchiveDownload,
    option: ArchiveDownloadOption,
    root: DocumentFile,
    finalName: String,
    partial: DocumentFile,
  ): Long? {
    val key = downloadKey(entry.identifier, entry.fileName)
    val existing = loadSegmentState(key)
    // Junção anterior terminou mas o processo morreu antes de limpar o
    // estado: o parcial já está completo, nada a baixar de novo.
    if (existing != null && partial.length() == existing.total) {
      root.listFiles()
        .filter { it.name?.startsWith(".$finalName.partial.seg") == true }
        .forEach { it.delete() }
      saveSegmentState(key, null)
      return existing.total
    }

    val total: Long
    val count: Int
    if (existing != null) {
      total = existing.total
      count = existing.count
    } else {
      // Arquivo sabidamente pequeno: nem sonda, conexão única resolve.
      if (option.bytes in 1 until SEGMENT_MIN_TOTAL) return null
      // Sonda de 1 byte: confirma suporte a Range e o tamanho real.
      val probe = openDownloadConnection(option.downloadUrl, 0L, option.requestHeaders, option.userAgent, rangeEnd = 0L)
      try {
        when (val status = probe.responseCode) {
          HttpURLConnection.HTTP_PARTIAL -> {
            total = probe.getHeaderField("Content-Range")
              ?.substringAfterLast('/')?.toLongOrNull() ?: return null
          }
          403, 410 -> error(
            "O link de download expirou ou foi recusado pelo servidor (HTTP $status). " +
              "Gere um novo link na Loja e tente novamente."
          )
          429, 503 -> error(
            "O servidor limitou as conexões de download (HTTP $status). " +
              "Aguarde um pouco e toque em Continuar download."
          )
          // 200 = servidor ignorou o Range; demais status: a conexão
          // única produz o erro/fluxo de sempre.
          else -> return null
        }
      } finally {
        probe.disconnect()
      }
      if (total < SEGMENT_MIN_TOTAL) return null
      // 4 conexões até 512 MiB; 8 acima disso (jogos de vários GB).
      count = if (total >= SEGMENT_LARGE_TOTAL) 8 else 4
      saveSegmentState(key, SegmentState(total, count))
    }

    val segmentSize = (total + count - 1) / count
    val ranges = (0 until count).map { index ->
      val start = index * segmentSize
      val end = minOf(total, start + segmentSize) - 1
      start to end
    }.filter { (start, end) -> end >= start }
    val segmentFiles = ranges.indices.map { index ->
      val name = ".$finalName.partial.seg$index"
      root.findFile(name)
        ?: root.createFile("application/octet-stream", name)
        ?: error("Não foi possível criar o arquivo de parte do download na pasta de destino.")
    }
    val donePerSegment = ranges.mapIndexed { index, (start, end) ->
      val segmentLength = end - start + 1
      var saved = segmentFiles[index].length().coerceAtLeast(0L)
      if (saved > segmentLength) {
        // Parte maior que o intervalo: estado inconsistente, recomeça a parte.
        runCatching { app.contentResolver.openOutputStream(segmentFiles[index].uri, "w")?.close() }
        saved = 0L
      }
      AtomicLong(saved)
    }

    coroutineScope {
      val updater = launch {
        while (true) {
          update(entry.copy(
            done = donePerSegment.sumOf { it.get() },
            total = total,
            status = ArchiveDownload.Status.DOWNLOADING,
          ))
          delay(300)
        }
      }
      try {
        ranges.mapIndexed { index, (start, end) ->
          async {
            downloadSegment(app, option, segmentFiles[index], start, end, donePerSegment[index])
          }
        }.awaitAll()
      } finally {
        updater.cancel()
      }
    }

    val downloaded = donePerSegment.sumOf { it.get() }
    check(downloaded == total) {
      "Download em partes incompleto: esperado $total bytes, recebido $downloaded. O progresso foi preservado."
    }
    update(entry.copy(done = total, total = total, status = ArchiveDownload.Status.DOWNLOADING))

    // Junção das partes em ordem no ".partial". Se pausar/morrer aqui,
    // as partes continuam completas e a junção recomeça do zero sem
    // baixar nada de novo.
    app.contentResolver.openOutputStream(partial.uri, "w")?.use { output ->
      val buffer = ByteArray(256 * 1024)
      segmentFiles.forEach { segment ->
        app.contentResolver.openInputStream(segment.uri)?.use { input ->
          while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
          }
        } ?: error("Não foi possível ler uma parte do download para juntar o arquivo.")
      }
      output.flush()
    } ?: error("Não foi possível gravar na pasta de destino.")
    check(partial.length() == total) {
      "A junção das partes ficou incompleta. O progresso foi preservado para continuar."
    }
    segmentFiles.forEach { it.delete() }
    saveSegmentState(key, null)
    return total
  }

  /** Baixa um intervalo [start, end] para o arquivo da parte, retomando do tamanho já salvo. */
  private suspend fun downloadSegment(
    app: Context,
    option: ArchiveDownloadOption,
    segmentFile: DocumentFile,
    start: Long,
    end: Long,
    doneInSegment: AtomicLong,
  ) {
    val segmentLength = end - start + 1
    var attempt = 0
    while (true) {
      val existing = doneInSegment.get()
      if (existing >= segmentLength) return
      var retryAfterSeconds = 0L
      try {
        val connection = openDownloadConnection(
          option.downloadUrl, start + existing, option.requestHeaders, option.userAgent,
          rangeEnd = end,
        )
        try {
          val status = connection.responseCode
          when {
            status == HttpURLConnection.HTTP_PARTIAL -> {
              val contentRange = connection.getHeaderField("Content-Range") ?: ""
              check(Regex("""(?i)^bytes\s+${start + existing}-\d+/(?:\d+|\*)$""").matches(contentRange.trim())) {
                "O servidor retornou um intervalo diferente do solicitado. O progresso foi preservado."
              }
            }
            status == 403 || status == 410 -> error(
              "O link de download expirou ou foi recusado pelo servidor (HTTP $status). " +
                "Gere um novo link na Loja e tente novamente; o progresso foi preservado."
            )
            status == 429 || status == 503 -> {
              retryAfterSeconds = connection.getHeaderField("Retry-After")
                ?.toLongOrNull()?.coerceIn(0L, 30L) ?: 0L
              throw java.io.IOException("HTTP $status")
            }
            status in 500..599 -> throw java.io.IOException("HTTP $status")
            else -> error("Falha ao baixar uma parte do arquivo (HTTP $status). O progresso foi preservado.")
          }
          val contentType = connection.contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
          check(contentType != "text/html") {
            "O servidor devolveu uma página HTML em vez do arquivo. O link pode ter expirado; gere um novo na Loja."
          }
          app.contentResolver.openOutputStream(segmentFile.uri, if (existing > 0L) "wa" else "w")?.use { output ->
            connection.inputStream.use { input ->
              val buffer = ByteArray(256 * 1024)
              while (doneInSegment.get() < segmentLength) {
                currentCoroutineContext().ensureActive()
                // Nunca grava além do intervalo da parte, mesmo se o
                // servidor mandar mais bytes que o Range pedido.
                val limit = minOf(buffer.size.toLong(), segmentLength - doneInSegment.get()).toInt()
                val read = input.read(buffer, 0, limit)
                if (read < 0) break
                output.write(buffer, 0, read)
                doneInSegment.addAndGet(read.toLong())
              }
              output.flush()
            }
          } ?: error("Não foi possível gravar na pasta de destino.")
          check(doneInSegment.get() >= segmentLength) {
            throw java.io.EOFException("Parte do download terminou antes do esperado.")
          }
          return
        } finally {
          connection.disconnect()
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        val retryable = error is java.net.SocketException ||
          error is java.net.SocketTimeoutException ||
          error is java.io.EOFException ||
          error is java.net.UnknownHostException ||
          (error.message?.contains(Regex("HTTP (429|503|5\\d{2})")) == true)
        if (!retryable || attempt >= 3) {
          if (error.message?.contains(Regex("HTTP (429|503)")) == true) {
            error(
              "O servidor limitou as conexões de download. O progresso foi preservado; " +
                "aguarde um pouco e toque em Continuar download."
            )
          }
          throw error
        }
        attempt++
        // Backoff exponencial (2s, 4s, 8s), respeitando Retry-After:
        // servidor limitando não se resolve martelando mais conexões.
        delay(maxOf(retryAfterSeconds * 1_000L, 1_000L shl attempt))
      }
    }
  }

  /**
   * Imports a completed torrent file into the configured game folder.
   * Archive files are extracted there so the library scanner can discover the game.
   */
  suspend fun importTorrentFile(context: Context, title: String, source: File) = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    require(source.isFile && source.length() > 0L) { "O arquivo recebido pelo torrent não foi localizado ou está vazio." }
    val folderUri = AppPrefs(app).downloadFolderUri
      ?: error("Escolha uma pasta de destino em Configurações → Jogos antes de importar o jogo.")
    check(Storage.isFolderReady(app, folderUri)) { "A pasta de destino da Biblioteca não está disponível." }
    val hasWrite = app.contentResolver.persistedUriPermissions.any { it.uri == folderUri && it.isWritePermission }
    check(hasWrite) { "O RespawnX não tem permissão de gravação na pasta da Biblioteca. Selecione-a novamente." }
    val root = DocumentFile.fromTreeUri(app, folderUri)
      ?: error("Não foi possível abrir a pasta da Biblioteca.")
    check(root.canWrite()) { "A pasta da Biblioteca não permite gravação." }

    val extension = source.extension.lowercase(Locale.ROOT)
    if (extension in ARCHIVE_EXTENSIONS) {
      // Keep the original archive in the user-selected folder as well as the
      // extracted game, so torrent payloads are not hidden in app-private storage.
      // New installs get the RespawnX folder; an existing HakuX-named one
      // keeps being used, so nothing already downloaded is orphaned.
      val archivesFolder = (root.findFile("RespawnX - Arquivos Torrent")
        ?: root.findFile("HakuX - Arquivos Torrent"))
        ?.takeIf { it.isDirectory }
        ?: root.createDirectory("RespawnX - Arquivos Torrent")
        ?: error("Não foi possível criar a pasta para guardar os arquivos originais dos torrents.")
      val archiveName = uniqueName(archivesFolder, source.name)
      val savedArchive = archivesFolder.createFile("application/octet-stream", archiveName)
        ?: error("Não foi possível guardar o arquivo original do torrent.")
      try {
        app.contentResolver.openOutputStream(savedArchive.uri, "w")?.use { output ->
          source.inputStream().use { input -> BufferedOutputStream(output, GameArchiveExtractor.BUFFER_SIZE).use { buffered -> input.copyTo(buffered, GameArchiveExtractor.BUFFER_SIZE) } }
        } ?: error("Não foi possível gravar o arquivo original do torrent.")
      } catch (error: Exception) {
        savedArchive.delete()
        throw error
      }

      // Extração direta para pasta provisória na Biblioteca (Fase 1):
      // sem extrair no cache e copiar a árvore inteira depois.
      val folderName = uniqueName(root, safeFolderName(title))
      val provisional = root.createDirectory(".respawnx-extraindo-" + UUID.randomUUID().toString().take(8))
        ?: error("Não foi possível criar a pasta do jogo na Biblioteca.")
      try {
        val startedAt = System.currentTimeMillis()
        val entries = GameArchiveExtractor.extractToSink(source, safSink(app, provisional))
        check(entries.isNotEmpty()) { "O arquivo torrent não continha arquivos de jogo extraíveis." }
        validateExtractedSaf(app, provisional)
        logExtractionStage("torrent-direta", entries.sumOf { it.bytes }, startedAt)
        finishProvisionalFolder(app, root, provisional, folderName)
      } catch (error: Exception) {
        deleteTree(provisional)
        throw error
      }
    } else {
      val fileName = uniqueName(root, source.name)
      val outputFile = root.createFile("application/octet-stream", fileName)
        ?: error("Não foi possível criar o arquivo do jogo na Biblioteca.")
      app.contentResolver.openOutputStream(outputFile.uri, "w")?.use { output ->
        source.inputStream().use { input -> BufferedOutputStream(output, GameArchiveExtractor.BUFFER_SIZE).use { buffered -> input.copyTo(buffered, GameArchiveExtractor.BUFFER_SIZE) } }
      } ?: error("Não foi possível gravar o jogo na pasta da Biblioteca.")
    }
    mutableLibraryRefresh.tryEmit(Unit)
  }

  /** Adds a download to the in-memory FIFO queue. Only one transfer writes at a time. */
  @Synchronized
  fun enqueue(context: Context, identifier: String, title: String, option: ArchiveDownloadOption) {
    appContext = context.applicationContext
    val key = downloadKey(identifier, option.name)
    val existing = mutableDownloads.value.firstOrNull { downloadKey(it.identifier, it.fileName) == key }
    if (existing?.status in setOf(ArchiveDownload.Status.QUEUED, ArchiveDownload.Status.DOWNLOADING, ArchiveDownload.Status.COMPLETED)) return

    val entry = ArchiveDownload(identifier, title, option.name, total = option.bytes, downloadUrl = option.downloadUrl)
    requests[key] = option
    mutableDownloads.value = mutableDownloads.value.filterNot {
      downloadKey(it.identifier, it.fileName) == key
    } + entry
    persist()
    androidx.core.content.ContextCompat.startForegroundService(
      context.applicationContext,
      android.content.Intent(context.applicationContext, ArchiveDownloadService::class.java),
    )

    if (queueWorker?.isActive != true) {
      queueWorker = scope.launch { processQueue(context.applicationContext) }
    }
  }

  fun resume(context: Context, item: ArchiveDownload) {
    val url = item.downloadUrl ?: return
    val key = downloadKey(item.identifier, item.fileName)
    val saved = synchronized(this) { requests[key] }
    enqueue(context, item.identifier, item.title, ArchiveDownloadOption(item.fileName, item.total, url, saved?.requestHeaders.orEmpty(), saved?.userAgent))
  }

  private suspend fun processQueue(context: Context) {
    while (true) {
      val next = mutableDownloads.value.firstOrNull { it.status == ArchiveDownload.Status.QUEUED } ?: break
      val key = downloadKey(next.identifier, next.fileName)
      val option = requests[key]
      if (option == null) {
        update(next.copy(status = ArchiveDownload.Status.FAILED, error = "Não foi possível recuperar os dados deste download."))
        continue
      }
      activeKey = key
      activeTransfer = scope.launch { downloadOne(context, next, option) }
      activeTransfer?.join()
      activeTransfer = null
      activeKey = null
    }
  }

  private suspend fun downloadOne(app: Context, entry: ArchiveDownload, option: ArchiveDownloadOption) {
    update(entry.copy(status = ArchiveDownload.Status.DOWNLOADING))
    var partial: DocumentFile? = null
    var extractedFolder: DocumentFile? = null
    // Bytes já salvos para pausa/cancelamento/falha: no download em
    // partes o progresso mora nos arquivos .segN, não no ".partial".
    var savedBytes: () -> Long = { entry.done }
    val stagingArchive = File(app.cacheDir, "hakux-${UUID.randomUUID()}." + entry.fileName.substringAfterLast(".", "archive"))
    val stagingDirectory = File(app.cacheDir, "hakux-extract-${UUID.randomUUID()}")
    try {
      val prefs = AppPrefs(app)
      val folderUri = prefs.downloadFolderUri
        ?: error("Escolha uma pasta de destino em Configurações → Jogos antes de baixar.")
      check(Storage.isFolderReady(app, folderUri)) { "A pasta de destino não está disponível." }
      val hasWrite = app.contentResolver.persistedUriPermissions.any { it.uri == folderUri && it.isWritePermission }
      check(hasWrite) { "O RespawnX não tem permissão de gravação na pasta de destino. Selecione-a novamente." }
      val root = DocumentFile.fromTreeUri(app, folderUri)
        ?: error("Não foi possível abrir a pasta de destino.")
      check(root.canWrite()) { "A pasta de destino não permite gravação." }

      // Retomada após extração cancelada/com falha: o arquivo compactado
      // já baixado continua na pasta — reaproveita e vai direto extrair,
      // sem baixar o jogo inteiro de novo.
      val existingArchive = root.findFile(option.name)?.takeIf { file ->
        !file.isDirectory && file.length() > 0L &&
          (option.bytes <= 0L || file.length() == option.bytes) &&
          option.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in ARCHIVE_EXTENSIONS
      }
      val finalName = if (existingArchive != null) option.name else uniqueName(root, option.name)
      val partialName = ".$finalName.partial"
      partial = root.findFile(partialName)
        ?: root.createFile("application/octet-stream", partialName)
        ?: error("Não foi possível criar o arquivo temporário na pasta de destino.")
      savedBytes = {
        val segmentBytes = root.listFiles()
          .filter { it.name?.startsWith(".$finalName.partial.seg") == true }
          .sumOf { it.length().coerceAtLeast(0L) }
        maxOf(partial?.length()?.coerceAtLeast(0L) ?: 0L, segmentBytes)
      }
      var offset = partial!!.length().coerceAtLeast(0L)
      check(option.bytes <= 0L || offset <= option.bytes) { "O arquivo parcial é maior que o tamanho informado pelo servidor." }
      var completedBytes = offset
      var expectedTotal = option.bytes
      var activeOption = option
      var attempt = 0
      // O parcial já tem todos os bytes declarados (ex.: uma tentativa
      // anterior gravou tudo mas não chegou a renomear): não há nada a
      // baixar — vai direto para renomear/extrair. Sem isso, o Range
      // bytes=N- devolve HTTP 416 e o download falha para sempre.
      var transferFinished = existingArchive != null || (option.bytes > 0L && offset >= option.bytes)
      if (existingArchive != null) {
        completedBytes = existingArchive.length()
        expectedTotal = completedBytes
      }
      // Download em partes (estilo 1DM) para transferências novas ou com
      // estado de partes salvo. Parcial antigo de conexão única (offset
      // sem estado) continua pelo caminho de sempre, sem perder bytes.
      // Retornando null (sem Range, arquivo pequeno), cai para o loop
      // de conexão única abaixo, intacto.
      if (!transferFinished &&
        (offset == 0L || loadSegmentState(downloadKey(entry.identifier, entry.fileName)) != null)
      ) {
        val segmentedTotal = trySegmentedDownload(app, entry, option, root, finalName, partial!!)
        if (segmentedTotal != null) {
          completedBytes = segmentedTotal
          expectedTotal = segmentedTotal
          transferFinished = true
        }
      }
      var lastTransferError: Exception? = null
      while (!transferFinished && attempt < 4) {
        val connection = openDownloadConnection(activeOption.downloadUrl, offset, activeOption.requestHeaders, activeOption.userAgent)
        try {
          val status = connection.responseCode
          if (offset > 0L && status == HttpURLConnection.HTTP_OK) {
            // The origin ignored Range and is sending the file from byte zero.
            // Truncate the partial SAF file so the new response cannot duplicate bytes.
            // This fallback keeps the transfer usable even when the origin lacks resume support.
            offset = 0L
            completedBytes = 0L
            expectedTotal = connection.contentLengthLong.takeIf { it > 0L } ?: option.bytes
          } else if (offset > 0L) {
            // 416 = Requested Range Not Satisfiable (a constante
            // correspondente não existe na API usada pelo build —
            // por isso o literal).
            if (status == 416) {
              // O servidor não tem mais bytes para enviar: o parcial já
              // contém tudo o que ele tem (o tamanho declarado estava
              // errado). Considera a transferência concluída com o tamanho
              // real, em vez de falhar para sempre a cada nova tentativa.
              completedBytes = offset
              expectedTotal = offset
              transferFinished = true
              continue
            }
            check(status == HttpURLConnection.HTTP_PARTIAL) {
              "Não foi possível retomar o download (HTTP $status). O progresso parcial foi preservado."
            }
            val contentRange = connection.getHeaderField("Content-Range") ?: ""
            check(Regex("""(?i)^bytes\s+$offset-\d+/(?:\d+|\*)$""").matches(contentRange.trim())) {
              "O servidor retornou um intervalo diferente do solicitado. O arquivo parcial foi preservado."
            }
          } else {
            check(status in 200..299) { "Falha ao baixar o arquivo (HTTP $status)." }
          }
          val contentType = connection.contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
          if (contentType == "text/html") {
            val page = runCatching {
              (if (status >= 400) connection.errorStream else connection.inputStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            }.getOrDefault("")
            val diagnostic = page.replace(Regex("(?is)<script[^>]*>.*?</script>|<style[^>]*>.*?</style>|<[^>]+>"), " ")
              .replace(Regex("\\s+"), " ").trim().take(240)
            error("O servidor devolveu uma página HTML em vez do arquivo: ${diagnostic.ifBlank { "sem mensagem legível" }}")
          }
          val reportedLength = connection.contentLengthLong
          if (expectedTotal <= 0L) {
            expectedTotal = if (offset > 0L && reportedLength > 0L) {
              connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                ?: (reportedLength + offset)
            } else reportedLength.coerceAtLeast(0L)
          }
          app.contentResolver.openOutputStream(partial!!.uri, if (offset > 0L) "wa" else "w")?.use { output ->
            connection.inputStream.use { input ->
              val buffer = ByteArray(256 * 1024)
              var done = offset
              var lastUpdate = 0L
              while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                done += count
                val now = System.currentTimeMillis()
                if (now - lastUpdate >= 300) {
                  completedBytes = done
                  update(entry.copy(done = done, total = expectedTotal, status = ArchiveDownload.Status.DOWNLOADING))
                  lastUpdate = now
                }
              }
              output.flush()
              check(done > 0L) { "O servidor retornou um arquivo vazio." }
              if (option.bytes > 0L) {
                check(done == option.bytes) {
                  "Download incompleto: esperado ${option.bytes} bytes, recebido $done."
                }
              }
              completedBytes = done
              expectedTotal = expectedTotal.takeIf { it > 0L } ?: done
            }
          } ?: error("Não foi possível gravar na pasta de destino.")
          transferFinished = true
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (error: Exception) {
          lastTransferError = error
          offset = partial!!.length().coerceAtLeast(0L)
          completedBytes = offset
          val retryable = error is java.net.SocketException ||
            error is java.net.SocketTimeoutException ||
            error is java.io.EOFException ||
            error is java.net.UnknownHostException ||
            (error.message?.contains(Regex("HTTP 5\\d{2}")) == true)
          if (!retryable || attempt >= 3) throw error
          attempt++
          update(entry.copy(
            done = offset,
            total = expectedTotal,
            status = ArchiveDownload.Status.DOWNLOADING,
            error = "Conexão interrompida. Tentando retomar automaticamente (${attempt}/3)…",
          ))
          kotlinx.coroutines.delay(1_500L * attempt)
        } finally {
          connection.disconnect()
        }
      }
      if (!transferFinished) throw lastTransferError ?: java.io.IOException("Não foi possível concluir o download.")


      if (existingArchive == null) {
        check(partial!!.renameTo(finalName)) { "O download terminou, mas não foi possível finalizar o arquivo." }
      }
      val downloaded = root.findFile(finalName)
        ?: error("O arquivo baixado não foi localizado após a gravação.")
      partial = null

      val extension = finalName.substringAfterLast('.', "").lowercase(Locale.ROOT)
      if (extension in ARCHIVE_EXTENSIONS) {
        val key = downloadKey(entry.identifier, entry.fileName)
        update(entry.copy(done = 0L, total = completedBytes, status = ArchiveDownload.Status.EXTRACTING))
        // Progresso real da extração + watchdog: se nenhum byte avançar
        // por 3 minutos, falha com mensagem clara em vez de "extraindo"
        // para sempre. Cancelar/pausar aborta a extração de verdade
        // (checagem cooperativa a cada bloco) e o arquivo compactado
        // fica preservado para retomar sem baixar de novo.
        val lastProgressAt = AtomicLong(System.currentTimeMillis())
        var lastUiUpdate = 0L
        fun reportExtraction(extracted: Long, total: Long) {
          lastProgressAt.set(System.currentTimeMillis())
          val now = System.currentTimeMillis()
          if (now - lastUiUpdate >= 300) {
            lastUiUpdate = now
            update(entry.copy(
              done = extracted,
              total = if (total > 0L) total else completedBytes,
              status = ArchiveDownload.Status.EXTRACTING,
            ))
          }
        }
        val folderName = uniqueName(root, safeFolderName(entry.title))
        val shouldContinue = { synchronized(this@ArchiveXboxDownloads) { key !in cancelRequestedKeys && key !in pausingKeys } }
        // Fase 1 (2026-12-25): 7z/ZIP abrem NO LUGAR na pasta SAF e
        // extraem direto para pasta provisória na mesma pasta — somem
        // a cópia do compactado para o cache e a cópia do ISO extraído
        // de volta. RAR (junrar pede File) e provedor SAF sem seek
        // caem para o caminho antigo abaixo, intacto.
        var extractedDirectly = false
        if (extension == "7z" || extension == "zip") {
          val provisional = root.createDirectory(".respawnx-extraindo-" + UUID.randomUUID().toString().take(8))
          if (provisional == null) {
            Log.i(TAG, "extracao direta indisponivel (pasta provisoria), usando caminho antigo")
          } else {
            extractedFolder = provisional
            try {
              val startedAt = System.currentTimeMillis()
              var extractedBytes = 0L
              runExtractionWithWatchdog(key, lastProgressAt) {
                val pfd = app.contentResolver.openFileDescriptor(downloaded.uri, "r")
                  ?: throw DirectExtractionUnavailable("sem descritor do arquivo baixado")
                pfd.use {
                  val channel = java.io.FileInputStream(pfd.fileDescriptor).channel
                  // Sonda de seek: provedor sem seek (cartão/nuvem)
                  // cai para o caminho antigo antes de gravar nada.
                  runCatching {
                    val size = channel.size()
                    check(size > 0L)
                    channel.position(size - 1)
                    check(channel.read(java.nio.ByteBuffer.allocate(1)) == 1)
                    channel.position(0L)
                  }.getOrElse { throw DirectExtractionUnavailable("provedor SAF sem seek: ${it.message}") }
                  val entries = GameArchiveExtractor.extractChannelToSink(
                    channel, extension, safSink(app, provisional),
                    shouldContinue = shouldContinue,
                    onProgress = { extracted, total -> reportExtraction(extracted, total) },
                  )
                  extractedBytes = entries.sumOf { it.bytes }
                }
              }
              currentCoroutineContext().ensureActive()
              validateExtractedSaf(app, provisional)
              logExtractionStage("direta-$extension", extractedBytes, startedAt)
              finishProvisionalFolder(app, root, provisional, folderName)
              extractedFolder = null
              extractedDirectly = true
            } catch (unavailable: DirectExtractionUnavailable) {
              Log.i(TAG, "extracao direta indisponivel (${unavailable.message}), usando caminho antigo")
              deleteTree(provisional)
              extractedFolder = null
            } catch (error: Exception) {
              // Cancelamento/pausa e falha real: a pasta provisória é
              // apagada pelo catch externo via extractedFolder; o
              // compactado baixado fica preservado para retomar.
              if (error !is CancellationException) {
                deleteTree(provisional)
                extractedFolder = null
              }
              throw error
            }
          }
        }
        if (!extractedDirectly) {
          // Caminho antigo (RAR ou SAF sem seek): copia o compactado
          // para o cache, extrai lá e copia a árvore para a pasta
          // final — agora com buffer de 1 MiB e tempo por etapa no log.
          val copyInStartedAt = System.currentTimeMillis()
          app.contentResolver.openInputStream(downloaded.uri)?.use { input ->
            BufferedOutputStream(FileOutputStream(stagingArchive), GameArchiveExtractor.BUFFER_SIZE).use { output ->
              val buffer = ByteArray(GameArchiveExtractor.BUFFER_SIZE)
              var copied = 0L
              while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                output.write(buffer, 0, count)
                copied += count
                reportExtraction(copied, completedBytes)
              }
              logExtractionStage("antiga-copia-entrada", copied, copyInStartedAt)
            }
          } ?: error("Não foi possível abrir o arquivo compactado para extração.")

          val extractStartedAt = System.currentTimeMillis()
          runExtractionWithWatchdog(key, lastProgressAt) {
            GameArchiveExtractor.extract(
              stagingArchive,
              stagingDirectory,
              shouldContinue = shouldContinue,
              onProgress = { extracted, total -> reportExtraction(extracted, total) },
            )
          }
          logExtractionStage(
            "antiga-extracao-cache",
            stagingDirectory.walkTopDown().filter { it.isFile }.sumOf { it.length() },
            extractStartedAt,
          )
          currentCoroutineContext().ensureActive()
          extractedFolder = root.createDirectory(folderName)
            ?: error("Não foi possível criar a pasta do jogo extraído.")
          val copyOutStartedAt = System.currentTimeMillis()
          copyExtractedTree(app, stagingDirectory, extractedFolder!!)
          logExtractionStage(
            "antiga-copia-saida",
            stagingDirectory.walkTopDown().filter { it.isFile }.sumOf { it.length() },
            copyOutStartedAt,
          )
          extractedFolder = null
        }
        currentCoroutineContext().ensureActive()
        downloaded.delete()
        update(entry.copy(done = completedBytes, total = completedBytes, status = ArchiveDownload.Status.COMPLETED, outputName = folderName))
        mutableLibraryRefresh.tryEmit(Unit)
        // A entrada concluída permanece na lista (como os arquivos não
        // compactados): é ela que mostra "Concluído" na tela Downloads.
        // Removê-la aqui fazia o download sumir sem deixar rastro — a
        // linha sumia, a lista perdia o item e só restava tocar em
        // "Baixar" de novo (baixando o jogo inteiro outra vez). Quem
        // quiser tirar da lista usa "Remover da lista" na tela Downloads.
      } else {
        // Imagem direta também se valida antes do "concluído": extensão
        // .iso não prova volume Xbox, e entregar quebrado só aparece ao
        // iniciar ("não é um jogo de Xbox", log 2026-12-24).
        check(isValidXboxImage(app, downloaded, extension)) {
          "O download terminou, mas o arquivo não é um jogo de Xbox válido " +
            "(volume XDVDFS não encontrado). Apague o jogo e baixe novamente."
        }
        update(entry.copy(done = completedBytes, total = completedBytes, status = ArchiveDownload.Status.COMPLETED, outputName = finalName))
        mutableLibraryRefresh.tryEmit(Unit)
      }
    } catch (cancelled: CancellationException) {
      extractedFolder?.let { deleteTree(it) }
      val saved = runCatching { savedBytes() }.getOrDefault(entry.done)
      // Pausa pede o cancelamento do transfer por baixo: o item continua na
      // lista como PAUSADO (parcial preservado), pronto para retomar.
      // Cancelar de verdade vira CANCELLED. A distinção é a regra do
      // Cleilton: a linha de download só some em concluído, cancelado ou
      // removido — pausar não a esconde.
      val wasPaused = synchronized(this) { pausingKeys.remove(downloadKey(entry.identifier, entry.fileName)) }
      if (wasPaused) {
        update(entry.copy(done = saved, status = ArchiveDownload.Status.PAUSED, error = "Download pausado. Toque em Continuar download para retomar."))
      } else {
        update(entry.copy(done = saved, status = ArchiveDownload.Status.CANCELLED, error = if (saved > 0L) "Download interrompido. É possível continuar do ponto salvo." else "Download cancelado."))
      }
    } catch (error: Exception) {
      extractedFolder?.let { deleteTree(it) }
      val saved = runCatching { savedBytes() }.getOrDefault(entry.done)
      val reason = when (error) {
        is java.net.UnknownHostException -> "Sem resolução DNS para archive.org. Verifique a conexão e tente continuar."
        is java.net.SocketException -> "A conexão foi interrompida. O progresso foi preservado para continuar."
        else -> error.message ?: "Falha no download ou na extração. O progresso parcial foi preservado."
      }
      update(entry.copy(done = saved, status = ArchiveDownload.Status.FAILED, error = reason))
    } finally {
      synchronized(this) {
        pausingKeys.remove(downloadKey(entry.identifier, entry.fileName))
        cancelRequestedKeys.remove(downloadKey(entry.identifier, entry.fileName))
      }
      stagingArchive.delete()
      stagingDirectory.deleteRecursively()
    }
  }

  /**
   * O arquivo baixado é um disco Xbox de verdade? Mesmo critério do
   * núcleo (xdvdfs.c) e do extrator: magic do descritor XDVDFS nas
   * partições conhecidas; CSO/CCI pelo cabeçalho.
   */
  private fun isValidXboxImage(app: Context, file: DocumentFile, extension: String): Boolean = runCatching {
    app.contentResolver.openFileDescriptor(file.uri, "r")?.use { pfd ->
      java.io.FileInputStream(pfd.fileDescriptor).use { input ->
        val channel = input.channel
        fun ascii(offset: Long, length: Int): String? {
          val buffer = java.nio.ByteBuffer.allocate(length)
          var at = offset
          while (buffer.hasRemaining()) {
            val got = channel.read(buffer, at)
            if (got <= 0) return null
            at += got
          }
          return String(buffer.array(), Charsets.US_ASCII)
        }
        val magic = "MICROSOFT*XBOX*MEDIA"
        when (extension) {
          "cso" -> ascii(0L, 4) == "CISO"
          "cci" -> ascii(0L, 4) == "CCIM"
          "iso", "xiso" -> longArrayOf(0L, 0x18300000L, 0xFD90000L, 0x2080000L).any { partition ->
            val descriptor = partition + 32L * 2048L
            ascii(descriptor, magic.length) == magic &&
              ascii(descriptor + 2048L - magic.length, magic.length) == magic
          }
          else -> false
        }
      }
    } ?: false
  }.getOrDefault(false)

  /** Caminho direto indisponível neste provedor: usar o caminho antigo. */
  private class DirectExtractionUnavailable(message: String) : Exception(message)

  /** Log de etapa da extração com MB/s, para provar o ganho no aparelho. */
  private fun logExtractionStage(stage: String, bytes: Long, startedAtMs: Long) {
    val elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)
    val mbps = bytes.toDouble() / (1024.0 * 1024.0) / (elapsedMs / 1000.0)
    Log.i(TAG, "extracao etapa=$stage bytes=$bytes tempoMs=$elapsedMs velocidadeMBs=${"%.1f".format(Locale.US, mbps)}")
  }

  /**
   * Sink de extração direto numa pasta SAF: cria subpastas/arquivos na
   * pasta final, buffer de 1 MiB, sem passar pelo cache privado.
   */
  private fun safSink(app: Context, folder: DocumentFile): GameArchiveExtractor.EntrySink {
    val directories = mutableMapOf("" to folder)
    fun directoryFor(relativeDir: String): DocumentFile {
      if (relativeDir.isEmpty()) return folder
      directories[relativeDir]?.let { return it }
      val parent = directoryFor(relativeDir.substringBeforeLast('/', ""))
      val name = relativeDir.substringAfterLast('/')
      val existing = parent.findFile(name)?.takeIf { it.isDirectory }
      val created = existing ?: parent.createDirectory(name)
        ?: error("Não foi possível criar a subpasta $name na pasta de destino.")
      directories[relativeDir] = created
      return created
    }
    return object : GameArchiveExtractor.EntrySink {
      override fun makeDirectory(relativePath: String) {
        directoryFor(relativePath)
      }
      override fun openFile(relativePath: String): java.io.OutputStream {
        val parent = directoryFor(relativePath.substringBeforeLast('/', ""))
        val name = relativePath.substringAfterLast('/')
        // Entrada repetida no compactado: sobrescreve, como no caminho
        // antigo em File, em vez de criar "nome (1).iso".
        parent.findFile(name)?.takeIf { !it.isDirectory }?.delete()
        val file = parent.createFile("application/octet-stream", name)
          ?: error("Não foi possível criar o arquivo extraído $name.")
        val raw = app.contentResolver.openOutputStream(file.uri, "w")
          ?: error("Não foi possível gravar o arquivo extraído $name.")
        return BufferedOutputStream(raw, GameArchiveExtractor.BUFFER_SIZE)
      }
    }
  }

  /** Valida a imagem extraída já na pasta SAF, antes de concluir. */
  private fun validateExtractedSaf(app: Context, folder: DocumentFile) {
    val images = mutableListOf<DocumentFile>()
    fun walk(dir: DocumentFile) {
      dir.listFiles().forEach { child ->
        if (child.isDirectory) walk(child)
        else if (child.name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) in setOf("iso", "xiso", "cso", "cci")) {
          images += child
        }
      }
    }
    walk(folder)
    check(images.isNotEmpty()) {
      "O arquivo foi extraído, mas não contém uma imagem de jogo compatível (.ISO, .XISO, .CSO ou .CCI)."
    }
    check(images.any { image ->
      isValidXboxImage(app, image, image.name!!.substringAfterLast('.', "").lowercase(Locale.ROOT))
    }) {
      "O arquivo foi extraído, mas a imagem não é um jogo de Xbox válido " +
        "(volume XDVDFS não encontrado). Apague o jogo e baixe novamente."
    }
  }

  /**
   * Pasta provisória validada vira a pasta final por renomeação na
   * mesma pasta SAF (sem copiar bytes). Provedor que recusa renomear
   * cai para cópia SAF->SAF, só nesse caso raro.
   */
  private suspend fun finishProvisionalFolder(app: Context, root: DocumentFile, provisional: DocumentFile, folderName: String) {
    if (provisional.renameTo(folderName)) return
    Log.i(TAG, "extracao: provedor recusou renomear pasta provisoria, copiando para a final")
    val target = root.createDirectory(folderName)
      ?: error("Não foi possível criar a pasta do jogo extraído.")
    try {
      copySafTree(app, provisional, target)
    } catch (error: Exception) {
      deleteTree(target)
      throw error
    }
    deleteTree(provisional)
  }

  private suspend fun copySafTree(app: Context, source: DocumentFile, target: DocumentFile) {
    source.listFiles().forEach { child ->
      currentCoroutineContext().ensureActive()
      val name = child.name ?: return@forEach
      if (child.isDirectory) {
        val directory = target.createDirectory(name)
          ?: error("Não foi possível criar a subpasta $name.")
        copySafTree(app, child, directory)
      } else {
        val outputFile = target.createFile("application/octet-stream", name)
          ?: error("Não foi possível criar o arquivo extraído $name.")
        app.contentResolver.openInputStream(child.uri)?.use { input ->
          app.contentResolver.openOutputStream(outputFile.uri, "w")?.use { rawOutput ->
            BufferedOutputStream(rawOutput, GameArchiveExtractor.BUFFER_SIZE).use { buffered -> input.copyTo(buffered, GameArchiveExtractor.BUFFER_SIZE) }
          } ?: error("Não foi possível gravar o arquivo extraído $name.")
        } ?: error("Não foi possível ler o arquivo extraído $name.")
      }
    }
  }

  /**
   * Roda a extração com watchdog de 3 minutos sem progresso e
   * cancelamento cooperativo, igual ao comportamento anterior.
   */
  private suspend fun runExtractionWithWatchdog(
    key: String,
    lastProgressAt: AtomicLong,
    block: () -> Unit,
  ) {
    coroutineScope {
      val extraction = async(Dispatchers.IO) { block() }
      try {
        while (!extraction.isCompleted) {
          currentCoroutineContext().ensureActive()
          if (System.currentTimeMillis() - lastProgressAt.get() > 180_000L) {
            synchronized(this@ArchiveXboxDownloads) { cancelRequestedKeys.add(key) }
            extraction.cancel()
            throw java.io.IOException(
              "A extração parou de avançar e foi interrompida. " +
                "O arquivo baixado foi preservado; toque em Continuar download para tentar extrair de novo."
            )
          }
          delay(500)
        }
        extraction.await()
      } catch (cancelled: CancellationException) {
        synchronized(this@ArchiveXboxDownloads) { cancelRequestedKeys.add(key) }
        extraction.cancel()
        throw cancelled
      } catch (error: Exception) {
        val userStopped = synchronized(this@ArchiveXboxDownloads) {
          key in cancelRequestedKeys || key in pausingKeys
        }
        if (error is ExtractionCancelledException && userStopped) throw CancellationException()
        throw error
      }
    }
  }

  private suspend fun copyExtractedTree(app: Context, source: File, target: DocumentFile, stagingRoot: File = source) {
    val safeRoot = stagingRoot.canonicalFile.path + File.separator
    source.listFiles()?.forEach { child ->
      currentCoroutineContext().ensureActive()
      check(child.canonicalFile.path.startsWith(safeRoot)) { "O arquivo extraído aponta para fora da pasta temporária." }
      if (child.isDirectory) {
        val directory = target.createDirectory(child.name)
          ?: error("Não foi possível criar a subpasta ${child.name}.")
        copyExtractedTree(app, child, directory, stagingRoot)
      } else if (child.isFile) {
        val outputFile = target.createFile("application/octet-stream", child.name)
          ?: error("Não foi possível criar o arquivo extraído ${child.name}.")
        app.contentResolver.openOutputStream(outputFile.uri, "w")?.use { rawOutput ->
          BufferedOutputStream(rawOutput, GameArchiveExtractor.BUFFER_SIZE).use { output ->
          child.inputStream().use { input ->
            val buffer = ByteArray(GameArchiveExtractor.BUFFER_SIZE)
            while (true) {
              currentCoroutineContext().ensureActive()
              val count = input.read(buffer)
              if (count < 0) break
              output.write(buffer, 0, count)
            }
            output.flush()
          }
          }
        } ?: error("Não foi possível gravar o arquivo extraído ${child.name}.")
      }
    }
  }

  private fun deleteTree(file: DocumentFile) {
    if (file.isDirectory) file.listFiles().forEach(::deleteTree)
    file.delete()
  }

  private fun safeFolderName(value: String): String =
    value.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trim('.').take(80).ifBlank { "Jogo Xbox" }

  /**
   * Pausa um download em andamento, extraindo ou na fila: o transfer para,
   * mas o item continua na lista como PAUSADO, com o progresso e o parcial
   * preservados, pronto para retomar com [resume]. Diferente de [cancel],
   * a pausa NÃO esconde a linha de download (regra do Cleilton: a linha só
   * some em concluído, cancelado ou removido).
   */
  @Synchronized
  fun pause(identifier: String, fileName: String) {
    val key = downloadKey(identifier, fileName)
    val item = mutableDownloads.value.firstOrNull { downloadKey(it.identifier, it.fileName) == key } ?: return
    if (activeKey == key && activeTransfer?.isActive == true) {
      pausingKeys.add(key)
      activeTransfer?.cancel()
      // Feedback imediato: o botão responde na hora mesmo durante a
      // extração; o catch confirma o mesmo estado ao abortar.
      update(item.copy(status = ArchiveDownload.Status.PAUSED, error = "Download pausado. Toque em Continuar download para retomar."))
    } else if (item.status == ArchiveDownload.Status.QUEUED) {
      update(item.copy(status = ArchiveDownload.Status.PAUSED, error = "Download pausado. Toque em Continuar download para retomar."))
    }
  }

  @Synchronized
  fun cancel(identifier: String, fileName: String) {
    val key = downloadKey(identifier, fileName)
    val item = mutableDownloads.value.firstOrNull { downloadKey(it.identifier, it.fileName) == key } ?: return
    if (activeKey == key && activeTransfer?.isActive == true) {
      cancelRequestedKeys.add(key)
      activeTransfer?.cancel()
      // Estado muda na hora (inclusive extraindo): cancelar nunca fica
      // preso esperando a extração terminar.
      update(item.copy(status = ArchiveDownload.Status.CANCELLED, error = "Download cancelado. É possível continuar do ponto salvo."))
    } else if (item.status == ArchiveDownload.Status.QUEUED) {
      update(item.copy(status = ArchiveDownload.Status.CANCELLED, error = "Download cancelado antes de iniciar."))
    } else if (item.status == ArchiveDownload.Status.PAUSED) {
      update(item.copy(status = ArchiveDownload.Status.CANCELLED, error = "Download cancelado."))
    }
  }

  /**
   * Remove o item da lista em qualquer estado. Se estiver baixando ou
   * extraindo, cancela antes (a extração cooperativa aborta e limpa os
   * resíduos temporários); arquivos já baixados/extraídos não são tocados.
   */
  @Synchronized
  fun remove(identifier: String, fileName: String) {
    val key = downloadKey(identifier, fileName)
    val item = mutableDownloads.value.firstOrNull { downloadKey(it.identifier, it.fileName) == key } ?: return
    if (activeKey == key && activeTransfer?.isActive == true) {
      cancelRequestedKeys.add(key)
      activeTransfer?.cancel()
    }
    mutableDownloads.value = mutableDownloads.value.filterNot {
      downloadKey(it.identifier, it.fileName) == key
    }
    requests.remove(key)
    saveSegmentState(key, null)
    persist()
  }

  @Deprecated("Use cancel(identifier, fileName) to cancel a specific queue item.")
  fun cancel() {
    mutableDownloads.value.firstOrNull { it.status == ArchiveDownload.Status.DOWNLOADING || it.status == ArchiveDownload.Status.EXTRACTING }
      ?.let { cancel(it.identifier, it.fileName) }
  }

  private fun downloadKey(identifier: String, fileName: String): String =
    "${identifier.lowercase(Locale.ROOT)}:${fileName.lowercase(Locale.ROOT)}"

  private fun update(item: ArchiveDownload) {
    mutableDownloads.value = mutableDownloads.value.map {
      if (it.identifier == item.identifier && it.fileName == item.fileName) item else it
    }
    persist()
  }

  private fun uniqueName(root: DocumentFile, requested: String): String {
    if (root.findFile(requested) == null) return requested
    val base = requested.substringBeforeLast('.', requested)
    val extension = requested.substringAfterLast('.', "")
    var index = 2
    while (true) {
      val candidate = if (extension.isBlank()) "$base ($index)" else "$base ($index).$extension"
      if (root.findFile(candidate) == null) return candidate
      index++
    }
  }

  private fun isRecognizedOpenLicense(value: String): Boolean {
    if (value.isBlank()) return false
    val uri = runCatching { android.net.Uri.parse(value.trim()) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.")
    if (scheme !in setOf("http", "https") || host != "creativecommons.org") return false

    val path = uri.path.orEmpty().trim('/').lowercase(Locale.ROOT)
    // Recognize standard Creative Commons families and versions, including
    // NC/ND variants whose terms may still permit the user's intended use.
    val licencePattern = Regex(
      """licenses/(?:by|by-sa|by-nc|by-nc-sa|by-nd|by-nc-nd)/(?:2\.0|2\.5|3\.0|4\.0)"""
    )
    return licencePattern.matches(path) ||
      path == "publicdomain/zero/1.0" ||
      path == "publicdomain/mark/1.0"
  }

  private fun encodePathSegment(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

  private const val TAG = "RespawnXExtracao"
  private const val SEGMENT_MIN_TOTAL = 32L * 1024 * 1024
  private const val SEGMENT_LARGE_TOTAL = 512L * 1024 * 1024
  private val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z")
  private val GAME_EXTENSIONS = setOf("iso", "xiso", "cso", "cci") + ARCHIVE_EXTENSIONS
}
