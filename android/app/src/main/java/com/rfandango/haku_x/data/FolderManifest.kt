package com.rfandango.haku_x.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import java.io.File
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Locale

/** Uma linha do manifesto de um jogo em pasta (antes de virar TSV). */
data class EntradaManifestoPasta(
  /** Caminho relativo à raiz do jogo, com "/", sem barra no começo. */
  val relativo: String,
  val ehPasta: Boolean,
  val tamanho: Long,
  /** URI do documento (arquivos); pastas não têm URI no manifesto. */
  val uri: String,
)

/**
 * As regras puras do manifesto que o núcleo lê (TSV UTF-8):
 * "F\t<rel>\t<size>\t<documentUri>" e "D\t<rel>\t0\t". O núcleo rejeita
 * "..", absolutos e caracteres de controle; aqui eles nem entram.
 */
object ManifestoPasta {
  /**
   * Um nome pode entrar no manifesto? Sem controle/tab/quebra de linha (o
   * TSV quebraria), sem "/" nem "\" (viraria outro caminho), nem "." ou
   * ".." (sairia da pasta do jogo).
   */
  fun nomeValido(nome: String): Boolean =
    nome.isNotEmpty() && nome != "." && nome != ".." &&
      nome.none { it.code < 0x20 || it.code == 0x7F || it == '/' || it == '\\' }

  /** O caminho relativo de um filho: prefixo ("" ou "a/b") + nome, com "/". */
  fun caminhoRelativo(prefixo: String, nome: String): String =
    if (prefixo.isEmpty()) nome else "$prefixo/$nome"

  fun linhaArquivo(relativo: String, tamanho: Long, uri: String): String =
    "F\t$relativo\t$tamanho\t$uri"

  fun linhaPasta(relativo: String): String = "D\t$relativo\t0\t"

  fun linha(entrada: EntradaManifestoPasta): String =
    if (entrada.ehPasta) linhaPasta(entrada.relativo)
    else linhaArquivo(entrada.relativo, entrada.tamanho, entrada.uri)

  /**
   * Ordem determinística (pelo caminho, sem caixa; a pasta antes do que ela
   * contém, pelo prefixo) e sem duplicados que só diferem na caixa — o
   * sistema de arquivos do Xbox não distingue caixa, e o primeiro na ordem
   * fica. Devolve as entradas prontas e quantas caíram como duplicadas.
   */
  fun preparar(entradas: List<EntradaManifestoPasta>): Pair<List<EntradaManifestoPasta>, Int> {
    val ordenadas = entradas.sortedWith(
      compareBy<EntradaManifestoPasta>(
        { it.relativo.lowercase(Locale.ROOT) },
        { it.relativo },
        { !it.ehPasta },
      )
    )
    val vistas = HashSet<String>()
    val prontas = ordenadas.filter { vistas.add(it.relativo.lowercase(Locale.ROOT)) }
    return prontas to (ordenadas.size - prontas.size)
  }
}

/** Falha ao preparar um jogo em pasta, já em português para mostrar ao usuário. */
class PastaJogoException(message: String) : Exception(message)

/**
 * O jogo em pasta pelo SAF: gerar o manifesto que o núcleo lê (sem copiar o
 * jogo — só a lista, com a URI de cada arquivo, aberta depois pela ponte),
 * contar o tamanho real da pasta e excluí-la recursivamente. Tudo bloqueia:
 * chamar fora da thread de UI. Nada aqui sai da pasta do jogo: só documentos
 * alcançados descendo dela são listados, contados ou apagados.
 */
object FolderManifest {
  private const val TAG = "hakuX-library"
  private const val MAX_PROFUNDIDADE = 64

  private val COLUNAS = arrayOf(
    Document.COLUMN_DOCUMENT_ID,
    Document.COLUMN_DISPLAY_NAME,
    Document.COLUMN_MIME_TYPE,
    Document.COLUMN_SIZE,
  )

  /** O manifesto gerado: o arquivo interno e o que ele contém. */
  data class Resultado(
    val arquivo: File,
    val xbeUri: Uri,
    val arquivos: Int,
    val pastas: Int,
    val bytes: Long,
  )

  /** Um documento alcançado descendo da raiz do jogo. */
  private data class Documento(
    val id: String,
    val relativo: String,
    val ehPasta: Boolean,
    val tamanho: Long,
    val uri: Uri,
    val profundidade: Int,
  )

  /**
   * Varre a pasta do jogo e escreve o manifesto atomicamente num arquivo
   * interno (filesDir/folder-manifests), devolvendo o caminho real para o
   * argumento "folder:<caminho>". Sem default.xbe na raiz, sem permissão de
   * listagem ou com uma subpasta ilegível: PastaJogoException em português,
   * e nenhum lançamento parcial.
   */
  fun gerar(context: Context, pastaUri: Uri): Resultado {
    val inicio = System.nanoTime()
    val documentos = listar(context, pastaUri)
    val xbe = documentos.firstOrNull {
      it.profundidade == 1 && !it.ehPasta &&
        GameScanner.ehDefaultXbe(it.relativo.substringAfterLast('/'), null)
    } ?: throw PastaJogoException(
      "Esta pasta não tem um default.xbe na raiz, então não é um jogo em pasta válido."
    )
    val entradas = documentos.map {
      EntradaManifestoPasta(it.relativo, it.ehPasta, it.tamanho, it.uri.toString())
    }
    val (prontas, duplicadas) = ManifestoPasta.preparar(entradas)
    if (duplicadas > 0) {
      Log.w(TAG, "manifesto: $duplicadas caminho(s) duplicado(s) só pela caixa ignorado(s)")
    }
    val dir = File(context.filesDir, "folder-manifests").apply { mkdirs() }
    val nome = "manifesto-" + MessageDigest.getInstance("SHA-1")
      .digest(pastaUri.toString().toByteArray())
      .take(10).joinToString("") { "%02x".format(it) } + ".tsv"
    val destino = File(dir, nome)
    val temporario = File(dir, "$nome.tmp")
    try {
      temporario.bufferedWriter(Charsets.UTF_8).use { w ->
        for (entrada in prontas) {
          w.write(ManifestoPasta.linha(entrada))
          w.write("\n")
        }
      }
      if (!temporario.renameTo(destino)) {
        temporario.copyTo(destino, overwrite = true)
        temporario.delete()
      }
    } catch (e: Exception) {
      temporario.delete()
      throw PastaJogoException("Não foi possível preparar o jogo em pasta: ${e.message ?: "erro ao escrever o manifesto"}.")
    }
    val arquivos = prontas.count { !it.ehPasta }
    val pastas = prontas.count { it.ehPasta }
    val bytes = prontas.filter { !it.ehPasta }.sumOf { it.tamanho }
    val ms = (System.nanoTime() - inicio) / 1_000_000
    Log.i(TAG, "manifesto: $arquivos arquivo(s), $pastas pasta(s), $bytes byte(s) em $ms ms")
    return Resultado(destino, xbe.uri, arquivos, pastas, bytes)
  }

  /** O tamanho real da pasta do jogo (todos os arquivos dentro dela). Bloqueia. */
  fun tamanho(context: Context, pastaUri: Uri): Long =
    listar(context, pastaUri).filter { !it.ehPasta }.sumOf { it.tamanho }

  /** O default.xbe na raiz da pasta, ou null (sem listagem ou sem ele). Bloqueia. */
  fun defaultXbe(context: Context, pastaUri: Uri): Uri? = try {
    filhos(context, pastaUri, raizId(context, pastaUri))
      .firstOrNull { !it.ehPasta && GameScanner.ehDefaultXbe(it.nome, it.mime) }
      ?.let { DocumentsContract.buildDocumentUriUsingTree(pastaUri, it.id) }
  } catch (_: Exception) {
    null
  }

  /**
   * Exclui a pasta do jogo inteira: os filhos antes das pastas (recursão
   * explícita, sem confiar que o provedor apague recursivamente), e por fim
   * a própria pasta. Devolve se a raiz sumiu e os caminhos relativos que
   * não puderam ser excluídos. Nunca toca nada fora da pasta do jogo.
   */
  fun excluir(context: Context, pastaUri: Uri): Pair<Boolean, List<String>> {
    val documentos = try {
      listar(context, pastaUri)
    } catch (e: PastaJogoException) {
      return false to listOf(e.message ?: "a pasta do jogo")
    }
    val falhas = ArrayList<String>()
    // Mais fundo primeiro: um arquivo antes da pasta que o contém.
    for (doc in documentos.sortedByDescending { it.profundidade }) {
      val apagou = runCatching {
        DocumentsContract.deleteDocument(context.contentResolver, doc.uri)
      }.getOrDefault(false)
      if (!apagou) falhas += doc.relativo
    }
    val raizApagou = runCatching {
      DocumentsContract.deleteDocument(context.contentResolver, pastaUri)
    }.getOrDefault(false)
    if (!raizApagou && falhas.isEmpty()) falhas += pastaUri.lastPathSegment ?: "a pasta do jogo"
    Log.i(TAG, "excluir pasta: raiz=${if (raizApagou) "apagada" else "ficou"}, falhas=${falhas.size}")
    return raizApagou to falhas
  }

  private data class Filho(val id: String, val nome: String, val mime: String?, val tamanho: Long) {
    val ehPasta: Boolean get() = mime == Document.MIME_TYPE_DIR
  }

  private fun raizId(context: Context, pastaUri: Uri): String = try {
    if (DocumentsContract.isDocumentUri(context, pastaUri)) {
      DocumentsContract.getDocumentId(pastaUri)
    } else {
      DocumentsContract.getTreeDocumentId(pastaUri)
    }
  } catch (_: IllegalArgumentException) {
    throw PastaJogoException("A pasta do jogo não pôde ser identificada. Selecione a pasta de jogos novamente nas configurações.")
  }

  /**
   * Todos os documentos dentro da pasta do jogo (a raiz não entra), descendo
   * só por ela. Nome inválido para o manifesto (controle/tab/quebra, "/",
   * "..") é ignorado com registro — uma pasta assim não é descida. Pasta
   * ilegível ou ciclo do provedor: PastaJogoException, sem resultado parcial.
   */
  private fun listar(context: Context, pastaUri: Uri): List<Documento> {
    val raiz = raizId(context, pastaUri)
    val out = ArrayList<Documento>()
    val visitadas = HashSet<String>()
    visitadas += raiz
    // (id da pasta, caminho relativo dela, profundidade dela)
    val pilha = ArrayDeque<Triple<String, String, Int>>()
    pilha.add(Triple(raiz, "", 0))
    var ignorados = 0
    while (pilha.isNotEmpty()) {
      val (id, prefixo, profundidade) = pilha.removeLast()
      if (profundidade > MAX_PROFUNDIDADE) {
        throw PastaJogoException("A pasta do jogo é profunda demais para ser preparada.")
      }
      val filhos = try {
        filhos(context, pastaUri, id)
      } catch (e: PastaJogoException) {
        throw e
      } catch (_: Exception) {
        throw PastaJogoException(
          "Não foi possível listar a pasta do jogo. Verifique se o armazenamento está acessível " +
            "e se o aplicativo ainda tem permissão na pasta de jogos."
        )
      }
      for (filho in filhos) {
        if (!ManifestoPasta.nomeValido(filho.nome)) {
          ignorados++
          continue
        }
        val relativo = ManifestoPasta.caminhoRelativo(prefixo, filho.nome)
        out += Documento(
          id = filho.id,
          relativo = relativo,
          ehPasta = filho.ehPasta,
          tamanho = filho.tamanho,
          uri = DocumentsContract.buildDocumentUriUsingTree(pastaUri, filho.id),
          profundidade = profundidade + 1,
        )
        if (filho.ehPasta) {
          if (!visitadas.add(filho.id)) {
            throw PastaJogoException("A pasta do jogo contém um ciclo e não pôde ser preparada.")
          }
          pilha.add(Triple(filho.id, relativo, profundidade + 1))
        }
      }
    }
    if (ignorados > 0) {
      Log.w(TAG, "pasta do jogo: $ignorados nome(s) inválido(s) ignorado(s)")
    }
    return out
  }

  /** Os filhos diretos de uma pasta, numa consulta só. */
  private fun filhos(context: Context, pastaUri: Uri, id: String): List<Filho> {
    val uri = DocumentsContract.buildChildDocumentsUriUsingTree(pastaUri, id)
    val cursor = context.contentResolver.query(uri, COLUNAS, null, null, null)
      ?: throw PastaJogoException(
        "Não foi possível listar a pasta do jogo. Verifique se o armazenamento está acessível " +
          "e se o aplicativo ainda tem permissão na pasta de jogos."
      )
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
}
