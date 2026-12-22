package com.rfandango.haku_x.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import java.util.ArrayDeque
import java.util.Locale

/** Como o jogo está guardado: uma imagem de disco, ou uma pasta com default.xbe na raiz. */
enum class FormatoJogo { IMAGEM, PASTA }

/**
 * A game; title is the file's (or folder's) name until its disc's own title
 * is read (DiscInfoCache). relativePath is within folder, the games folder
 * it was found in. A folder game (formato PASTA): uri is the game's own
 * folder, relativePath that folder's path, sizeBytes its default.xbe's size
 * (the folder's whole size is only counted when it's asked for: deleting),
 * and xbeUri the default.xbe itself, for its certificate.
 */
data class Game(
  val title: String,
  val uri: Uri,
  val relativePath: String,
  val sizeBytes: Long,
  val folder: Uri,
  val formato: FormatoJogo = FormatoJogo.IMAGEM,
  val xbeUri: Uri? = null,
) {
  val emPasta: Boolean get() = formato == FormatoJogo.PASTA
}

/** Um filho de uma pasta listada pelo SAF: o que a decisão pasta-jogo/coleção precisa. */
data class FilhoPasta(val nome: String, val mime: String?, val tamanho: Long)

/** Um candidato a card da biblioteca, para a regra de um card por disco. */
data class CandidatoCard(
  val chave: String,
  val formato: FormatoJogo,
  /** Title ID e versão do certificado; null: disco ainda não lido ou sem ID. */
  val release: Pair<Long, Long>?,
  val fullDump: Boolean,
  val nome: String,
)

/**
 * Um card por disco (title ID + versão), sem colapsar formatos diferentes:
 * a cópia em pasta e a imagem do mesmo disco são cards diferentes; dentro do
 * mesmo formato vale a regra de sempre (XISO sobre dump completo, depois o
 * primeiro nome). Sem release conhecido, todos mostram. Devolve as chaves
 * escolhidas.
 */
fun escolherUmCardPorDisco(candidatos: List<CandidatoCard>): Set<String> {
  val escolhidos = HashSet<String>()
  candidatos.filter { it.release == null }.forEach { escolhidos += it.chave }
  candidatos.filter { it.release != null }
    .groupBy { it.formato to it.release }
    .values
    .forEach { mesmo ->
      val xisos = mesmo.filter { !it.fullDump }
      escolhidos += xisos.ifEmpty { mesmo }
        .minBy { it.nome.lowercase(Locale.ROOT) }.chave
    }
  return escolhidos
}

/** The games in a folder (and its subfolders): a listing, no image is opened. */
object GameScanner {
  private const val TAG = "RespawnX-library"
  // .chd entra na listagem como os outros formatos comprimidos; abrir é do
  // núcleo — se ele não abrir um CHD, o erro aparece ao lançar, como num
  // .cso/.cci inválido. Não prometer além disso na UI.
  private val gameExts = setOf("iso", "xiso", "cso", "cci", "chd")

  /** O MIME de pasta do SAF (Document.MIME_TYPE_DIR), como texto para a lógica pura. */
  const val MIME_PASTA = "vnd.android.document/directory"

  /**
   * É o executável do jogo? Pelo nome, sem caixa; um provedor que não diz o
   * MIME (nulo/vazio) não esconde o jogo, mas uma pasta com esse nome não é.
   */
  fun ehDefaultXbe(nome: String, mime: String?): Boolean =
    nome.equals("default.xbe", ignoreCase = true) && mime != MIME_PASTA

  /** A pasta é um jogo (tem default.xbe entre os filhos diretos), e não uma coleção. */
  fun pastaEhJogo(filhos: List<FilhoPasta>): FilhoPasta? =
    filhos.firstOrNull { ehDefaultXbe(it.nome, it.mime) }

  /**
   * Every folder's games, by title. A file (or folder game) two folders
   * reach (one inside the other) is listed once: its document is the same,
   * its URIs (one per folder) are not. Blocking.
   */
  fun scan(context: Context, folders: List<Uri>): List<Game> {
    val seen = HashSet<String>()
    return folders.flatMap { scan(context, it) }
      .filter { seen.add(documentId(it.uri)) }
      .sortedBy { it.title.lowercase(Locale.ROOT) }
  }

  private fun documentId(uri: Uri): String =
    try {
      DocumentsContract.getDocumentId(uri)
    } catch (_: IllegalArgumentException) {
      uri.toString()
    }

  private val CHILD_COLUMNS = arrayOf(
    Document.COLUMN_DOCUMENT_ID,
    Document.COLUMN_DISPLAY_NAME,
    Document.COLUMN_MIME_TYPE,
    Document.COLUMN_SIZE,
  )

  /** Uma pasta a listar: o documento, o caminho relativo dela (com "/" no fim, "" na raiz) e o nome dela. */
  private data class PastaAListar(val id: String, val prefixo: String, val nome: String?)

  private data class Filho(val id: String, val nome: String, val mime: String?, val tamanho: Long)

  /**
   * Blocking (SAF listing): call off the main thread. One query a folder for
   * its children's IDs, names, types and sizes (DocumentFile asked the
   * provider again for each child's name, type, type and size: 38 games
   * took the Odin 270 ms). The URIs are DocumentFile's.
   *
   * A folder with a default.xbe among its children is one folder game: it
   * is emitted whole and never descended into (images inside it are the
   * game's files, not other games). That includes a games folder that is
   * itself a game. Folders without one are collections, descended as before.
   */
  fun scan(context: Context, folder: Uri): List<Game> {
    val rootId = try {
      if (DocumentsContract.isDocumentUri(context, folder)) {
        DocumentsContract.getDocumentId(folder)
      } else {
        DocumentsContract.getTreeDocumentId(folder)
      }
    } catch (_: IllegalArgumentException) {
      return emptyList()
    }
    val stack = ArrayDeque<PastaAListar>()
    stack.add(PastaAListar(rootId, "", null))

    val games = ArrayList<Game>()
    while (stack.isNotEmpty()) {
      val atual = stack.removeLast()
      val filhos = try {
        listarFilhos(context, folder, atual.id)
      } catch (_: Exception) {
        // a folder that can't be listed now (its card out) is left out
        continue
      }
      val temXbe = pastaEhJogo(filhos.map { FilhoPasta(it.nome, it.mime, it.tamanho) }) != null
      if (temXbe) {
        val xbeFilho = filhos.first { ehDefaultXbe(it.nome, it.mime) }
        // Na raiz, o caminho relativo é o nome da própria pasta de jogos.
        val nomePasta = atual.nome ?: nomeDoDocumento(context, folder, atual.id) ?: "Jogo em pasta"
        val relativePath = if (atual.prefixo.isEmpty()) nomePasta else atual.prefixo.removeSuffix("/")
        val titulo = tituloPasta(nomePasta)
        Log.i(TAG, "scan: jogo em pasta \"$titulo\"")
        games += Game(
          title = titulo,
          uri = DocumentsContract.buildDocumentUriUsingTree(folder, atual.id),
          relativePath = relativePath,
          sizeBytes = xbeFilho.tamanho,
          folder = folder,
          formato = FormatoJogo.PASTA,
          xbeUri = DocumentsContract.buildDocumentUriUsingTree(folder, xbeFilho.id),
        )
        continue
      }
      for (filho in filhos) {
        if (filho.mime == Document.MIME_TYPE_DIR) {
          // Converted dumps wait in their own folder, out of the library.
          if (!filho.nome.equals(XisoConverter.ORIGINALS_FOLDER, ignoreCase = true)) {
            stack.add(PastaAListar(filho.id, "${atual.prefixo}${filho.nome}/", filho.nome))
          }
          continue
        }
        if (filho.mime.isNullOrEmpty() || !isSupported(filho.nome)) {
          continue
        }
        games += Game(
          title = toTitle(filho.nome),
          uri = DocumentsContract.buildDocumentUriUsingTree(folder, filho.id),
          relativePath = atual.prefixo + filho.nome,
          sizeBytes = filho.tamanho,
          folder = folder,
        )
      }
    }

    // A raw .iso with a converted .xiso.iso beside it is shown once.
    val paths = games.mapTo(HashSet()) { it.relativePath.lowercase(Locale.ROOT) }
    games.removeAll { game ->
      val lower = game.relativePath.lowercase(Locale.ROOT)
      game.formato == FormatoJogo.IMAGEM &&
        lower.endsWith(".iso") && !lower.endsWith(".xiso.iso") &&
        paths.contains(lower.substringBeforeLast(".iso") + ".xiso.iso")
    }
    games.sortBy { it.title.lowercase(Locale.ROOT) }
    return games
  }

  /** Os filhos diretos de uma pasta, numa consulta só. Lança se o provedor recusar. */
  private fun listarFilhos(context: Context, folder: Uri, id: String): List<Filho> {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, id)
    val cursor = context.contentResolver.query(children, CHILD_COLUMNS, null, null, null)
      ?: return emptyList()
    val out = ArrayList<Filho>()
    cursor.use { c ->
      while (c.moveToNext()) {
        val childId = c.getString(0) ?: continue
        val name = c.getString(1) ?: continue
        out += Filho(childId, name, c.getString(2), if (c.isNull(3)) 0L else c.getLong(3))
      }
    }
    return out
  }

  /** O nome de exibição de um documento (a raiz, quando ela é o próprio jogo), ou null. */
  private fun nomeDoDocumento(context: Context, folder: Uri, id: String): String? = try {
    val uri = DocumentsContract.buildDocumentUriUsingTree(folder, id)
    context.contentResolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
      if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
    }
  } catch (_: Exception) {
    null
  }

  private fun isSupported(name: String): Boolean {
    val lower = name.lowercase(Locale.ROOT)
    if (lower.endsWith(".xiso.iso")) {
      return true
    }
    val ext = lower.substringAfterLast('.', "")
    return ext.isNotEmpty() && ext in gameExts
  }

  /** A game's title from its file's name (toTitle); brackets kept when asked. */
  fun fileTitle(relativePath: String, brackets: Boolean = false): String =
    toTitle(relativePath.substringAfterLast('/'), brackets)

  /** O título inicial de um jogo em pasta: o nome da pasta, limpo como o de um arquivo (sem tirar "extensão"). */
  fun tituloPasta(nomePasta: String, brackets: Boolean = false): String {
    val name = nomePasta.trim()
    if (brackets) return name
    return name.replace(BRACKETED, " ").replace(SPACES, " ").trim().ifEmpty { name }
  }

  /** O título de um caminho relativo, conforme o formato (pasta não tem extensão a tirar). */
  fun tituloDoCaminho(relativePath: String, formato: FormatoJogo, brackets: Boolean = false): String =
    if (formato == FormatoJogo.PASTA) {
      tituloPasta(relativePath.substringAfterLast('/'), brackets)
    } else {
      fileTitle(relativePath, brackets)
    }

  /**
   * A file's name as a title: the extension dropped, and anything in
   * brackets too ("(USA, Japan) (En,Ja)", "[!]"), unless that leaves nothing.
   */
  private fun toTitle(fileName: String, brackets: Boolean = false): String {
    val lower = fileName.lowercase(Locale.ROOT)
    val name = when {
      lower.endsWith(".xiso.iso") -> fileName.dropLast(".xiso.iso".length)
      fileName.contains('.') -> fileName.substringBeforeLast('.')
      else -> fileName
    }.trim()
    if (brackets) return name
    return name.replace(BRACKETED, " ").replace(SPACES, " ").trim().ifEmpty { name }
  }

  // Every bracket escaped: Android's ICU regex rejects a bare '}' (and ']').
  private val BRACKETED = Regex("""\([^\)]*\)|\[[^\]]*\]|\{[^\}]*\}""")
  private val SPACES = Regex("""\s+""")
}
