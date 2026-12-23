package com.rfandango.haku_x.ui.store

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.rfandango.haku_x.data.store.ArchiveXboxItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal data class GameMediaVideo(val title: String, val thumbnail: String, val url: String)

internal data class ArchiveGameInfo(
  val description: String,
  val cover: String?,
  val background: String?,
  val screenshots: List<String>,
  val videos: List<GameMediaVideo>,
  val developer: String?,
  val publisher: String?,
  val releaseDate: String?,
  val genres: List<String>,
  val rating: String?,
  val platforms: String?,
  val sourceLabel: String,
)

/**
 * Ficha do jogo: somente conteúdo da versão Xbox Clássico (região
 * europeia ou americana). Mídia de PC/PS2/GameCube nunca é apresentada
 * como se fosse do Xbox: capturas e vídeos de outras plataformas são
 * excluídos, e data/publicadora/desenvolvedora preferem o lançamento
 * Xbox quando a fonte distingue plataformas.
 *
 * Fontes gratuitas sem chave: Wikipedia (PT/EN) + Wikidata + imagens do
 * próprio artigo (capturas fair-use hospedadas na Wikipedia, não no
 * Commons) + Wikimedia Commons. Steam entra só como complemento textual
 * (descrição/gênero/avaliação) de título exato — sem capturas, vídeos,
 * data ou plataformas da versão PC. RAWG/IGDB/TheGamesDB/MobyGames/
 * ScreenScraper exigem chave/conta, por isso não são usados.
 */
internal object ArchiveGameInfoRepository {
  private val memoryCache = ConcurrentHashMap<String, ArchiveGameInfo>()
  private const val CACHE_PREFS = "hakux_game_details_cache"
  private const val CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000

  fun load(context: Context, rawTitle: String, yearHint: String?, genreHint: String?, fallbackDescription: String): ArchiveGameInfo {
    val title = cleanTitle(rawTitle)
    val key = normalize(title)
    memoryCache[key]?.let { return it }
    readDiskCache(context, key)?.let { memoryCache[key] = it; return it }

    val wiki = wikipediaGame(title)
    val wikidata = wiki?.wikibaseId?.let(::wikidataDetails)
    val steam = steamSupplement(title)
    val articleShots = wiki?.let { articleImages(it.language, it.pageTitle) }.orEmpty()
    val commonsShots = commonsScreenshots(title)
    // Capturas: só Xbox ou sem plataforma identificada no nome do arquivo;
    // qualquer marca de outra plataforma exclui a imagem.
    val screenshots = (articleShots + commonsShots).distinct().take(18)

    val description = wiki?.extract?.takeIf { it.isNotBlank() }
      ?: steam?.description?.takeIf { it.isNotBlank() }
      ?: fallbackDescription.takeIf { it.isNotBlank() && !it.startsWith("Jogo Xbox Clássico · arquivo") }
      ?: "Ainda não há uma descrição confiável disponível para este jogo."
    val sources = buildList {
      if (wiki != null) add("Wikipedia")
      if (wikidata != null) add("Wikidata")
      if (screenshots.isNotEmpty()) add("imagens do artigo")
      if (steam != null) add("Steam (texto complementar)")
    }
    val info = ArchiveGameInfo(
      description = description,
      cover = wiki?.thumbnail,
      background = screenshots.firstOrNull() ?: wiki?.thumbnail,
      screenshots = screenshots,
      videos = emptyList(),
      developer = wikidata?.developer,
      publisher = wikidata?.publisher,
      releaseDate = wikidata?.xboxRelease ?: wikidata?.release ?: yearHint,
      genres = wikidata?.genres?.takeIf { it.isNotEmpty() }
        ?: steam?.genres?.takeIf { it.isNotEmpty() }
        ?: listOfNotNull(genreHint),
      rating = steam?.rating,
      platforms = "Xbox Clássico",
      sourceLabel = if (sources.isEmpty()) "Catálogo RespawnX" else sources.joinToString(" + "),
    )
    memoryCache[key] = info
    writeDiskCache(context, key, info)
    return info
  }

  // ---------- Títulos ----------

  /** Remove sufixos de região/idioma/edição do nome vindo do catálogo. */
  internal fun cleanTitle(raw: String): String {
    var result = raw.trim()
    while (true) {
      val stripped = result
        .replace(Regex("\\s*[\\(\\[][^)\\]]*[\\)\\]]\\s*$"), "")
        .replace(Regex("(?i)\\s*[-–]\\s*(usa|europe|japan|pal|ntsc|world|en|fr|de|es|it)(\\s*,\\s*(usa|europe|japan|pal|ntsc|world|en|fr|de|es|it))*\\s*$"), "")
        .trim()
      if (stripped == result || stripped.isBlank()) break
      result = stripped
    }
    return result.ifBlank { raw.trim() }
  }

  /** Variantes seguras do título para busca (franquia/subtítulo). */
  internal fun titleVariants(title: String): List<String> {
    val variants = linkedSetOf(title)
    variants += title.replace(" - ", ": ")
    variants += title.replace(Regex("(?i)^tom clancy'?s\\s+"), "")
    if (!title.startsWith("Tom Clancy", ignoreCase = true)) variants += "Tom Clancy's $title"
    if (title.startsWith("007")) {
      variants += "James Bond $title"
      variants += "James Bond 007: " + title.removePrefix("007").trim(' ', '-', ':')
    }
    variants += title.replace(Regex("(?i)^james bond\\s+"), "")
    return variants.filter { it.isNotBlank() }
  }

  internal fun normalize(value: String): String = java.text.Normalizer.normalize(
    value.replace("Æ", "Ae").replace("æ", "ae").replace("Ø", "O").replace("ø", "o"),
    java.text.Normalizer.Form.NFD)
    .replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)
    .replace(Regex("[^a-z0-9]+"), " ").trim()

  /**
   * Pontua um candidato contra o título do catálogo. Exato = 100; prefixo
   * de franquia conhecido (James Bond / Tom Clancy's) com o restante exato
   * = 95. Qualquer outro título mais longo/curto é rejeitado — "Black"
   * nunca vira "Black Myth: Wukong".
   */
  internal fun titleScore(candidate: String, title: String): Int {
    val cand = normalize(candidate.substringBefore(" ("))
    val target = normalize(title)
    if (cand == target) return 100
    for (prefix in listOf("james bond ", "tom clancy s ", "tom clancys ")) {
      if (cand == prefix + target || target == prefix + cand) return 95
    }
    // Subtítulo com dois-pontos vs hífen já normaliza igual; variante de
    // franquia completa também conta.
    for (variant in titleVariants(title)) {
      if (cand == normalize(variant)) return 95
    }
    return 0
  }

  // ---------- Wikipedia ----------

  private data class WikiGame(
    val language: String,
    val pageTitle: String,
    val extract: String,
    val thumbnail: String?,
    val wikibaseId: String?,
  )

  private fun wikipediaGame(title: String): WikiGame? {
    // PT primeiro (descrição em português), EN como reserva — a EN costuma
    // ter o artigo e as capturas dos títulos clássicos.
    for (language in listOf("pt", "en")) {
      val found = wikipediaSearch(language, title) ?: continue
      if (found.extract.isNotBlank()) return found
    }
    return null
  }

  private fun wikipediaSearch(language: String, title: String): WikiGame? {
    val candidates = linkedMapOf<String, Int>()
    for (variant in titleVariants(title).take(4)) {
      for (queryText in listOf("\"$variant\" video game", "$variant Xbox game")) {
        val query = URLEncoder.encode(queryText, "UTF-8")
        val results = getJson(
          "https://$language.wikipedia.org/w/api.php?action=query&list=search&srnamespace=0&srlimit=8&srsearch=$query&format=json",
        )?.optJSONObject("query")?.optJSONArray("search") ?: continue
        for (i in 0 until results.length()) {
          val candidate = results.optJSONObject(i)?.optString("title").orEmpty()
          val score = titleScore(candidate, title)
          if (score > (candidates[candidate] ?: -1)) candidates[candidate] = score
        }
      }
      if (candidates.values.any { it >= 95 }) break
    }
    for ((candidate, _) in candidates.entries.sortedByDescending { it.value }) {
      val slug = URLEncoder.encode(candidate.replace(' ', '_'), "UTF-8").replace("+", "%20")
      val summary = getJson("https://$language.wikipedia.org/api/rest_v1/page/summary/$slug") ?: continue
      val extract = summary.optString("extract")
      val description = summary.optString("description").lowercase(Locale.ROOT)
      val looksLikeGame = description.contains("video game") || description.contains("jogo") ||
        extract.lowercase(Locale.ROOT).let { it.contains("xbox") || it.contains("video game") || it.contains("jogo eletrônico") || it.contains("jogo eletronico") }
      if (!looksLikeGame) continue
      // Artigo com outro nome (ex.: Operation Flashpoint: Elite é o nome
      // Xbox de Cold War Crisis): só aceita se o texto cita o título
      // exato do catálogo junto do Xbox.
      val score = candidates[candidate] ?: 0
      if (score < 95) {
        val text = normalize(extract)
        if (!text.contains(normalize(title)) || !text.contains("xbox")) continue
      }
      return WikiGame(
        language = language,
        pageTitle = summary.optString("title").ifBlank { candidate },
        extract = extract,
        thumbnail = summary.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.startsWith("https://") },
        wikibaseId = summary.optString("wikibase_item").takeIf { it.matches(Regex("Q[0-9]+")) },
      )
    }
    return null
  }

  /**
   * Imagens do próprio artigo: é onde moram as capturas fair-use (o
   * Commons quase não tem captura de jogo comercial). Só entram imagens
   * sem marca de outra plataforma; nome com "xbox" tem prioridade.
   */
  private fun articleImages(language: String, pageTitle: String): List<String> {
    val titles = URLEncoder.encode(pageTitle, "UTF-8")
    val url = "https://$language.wikipedia.org/w/api.php?action=query&generator=images&titles=$titles" +
      "&gimlimit=50&prop=imageinfo&iiprop=url|size|mime&iiurlwidth=1280&format=json"
    val pages = getJson(url)?.optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
    val scored = mutableListOf<Pair<Int, String>>()
    val iterator = pages.keys()
    while (iterator.hasNext()) {
      val page = pages.optJSONObject(iterator.next()) ?: continue
      val fileTitle = page.optString("title")
      val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
      val mime = info.optString("mime")
      if (mime != "image/jpeg" && mime != "image/png") continue
      val width = info.optInt("width")
      val height = info.optInt("height")
      if (width < 320 || height < 180) continue
      val name = normalize(fileTitle.substringAfter(':').substringBeforeLast('.'))
      if (OTHER_PLATFORM_MARKERS.any { name.contains(it) }) continue
      if (NON_SCREENSHOT_MARKERS.any { name.contains(it) }) continue
      val imageUrl = info.optString("thumburl").ifBlank { info.optString("url") }
      if (!imageUrl.startsWith("https://")) continue
      var score = 0
      if (name.contains("xbox")) score += 40
      if (name.contains("screenshot") || name.contains("gameplay") || name.contains("screen")) score += 30
      if (width >= height) score += 10
      scored += score to imageUrl
    }
    return scored.sortedByDescending { it.first }.distinctBy { it.second }.take(12).map { it.second }
  }

  private val OTHER_PLATFORM_MARKERS = listOf(
    "playstation", "ps2", "ps3", "psx", "gamecube", "nintendo", "wii",
    "windows", " pc ", " pc", "steam", "dreamcast", "game boy", "gba",
    "xbox 360", "xbox one", "series x", "series s",
  )
  private val NON_SCREENSHOT_MARKERS = listOf(
    "logo", "icon", "map", "flag", "symbol", "cover", "boxart", "box art",
    "poster", "developer", "publisher", "award", "commons", "wiki",
  )

  private fun commonsScreenshots(title: String): List<String> {
    val query = URLEncoder.encode("\"$title\" Xbox screenshot", "UTF-8")
    val url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=$query&gsrnamespace=6&gsrlimit=20&prop=imageinfo&iiprop=url|size&iiurlwidth=1280&format=json&origin=*"
    val pages = getJson(url)?.optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
    val target = normalize(title)
    val matches = mutableListOf<String>()
    val iterator = pages.keys()
    while (iterator.hasNext()) {
      val page = pages.optJSONObject(iterator.next()) ?: continue
      val file = normalize(page.optString("title").substringAfter("File:").substringBeforeLast('.'))
      if (OTHER_PLATFORM_MARKERS.any { file.contains(it) }) continue
      val suffix = file.removePrefix(target).trim()
      val safe = file == target || (file.startsWith("$target ") &&
        (suffix.startsWith("screenshot") || suffix.startsWith("gameplay") || suffix.startsWith("xbox")))
      if (!safe) continue
      val image = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
      if (image.optInt("width") < 320 || image.optInt("height") < 180) continue
      val imageUrl = image.optString("thumburl").ifBlank { image.optString("url") }
      if (imageUrl.startsWith("https://")) matches += imageUrl
    }
    return matches.distinct().take(8)
  }

  // ---------- Wikidata ----------

  private data class WikidataInfo(
    val developer: String?,
    val publisher: String?,
    val release: String?,
    val xboxRelease: String?,
    val genres: List<String>,
  )

  private fun wikidataDetails(id: String): WikidataInfo? {
    val json = getJson("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$id&props=claims&format=json") ?: return null
    val claims = json.optJSONObject("entities")?.optJSONObject(id)?.optJSONObject("claims") ?: return null

    fun entityIds(property: String): List<String> {
      val array = claims.optJSONArray(property) ?: return emptyList()
      return buildList {
        for (i in 0 until array.length()) {
          array.optJSONObject(i)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")
            ?.optJSONObject("value")?.optString("id")?.takeIf { it.isNotBlank() }?.let(::add)
        }
      }.distinct()
    }

    // Rótulos em lote (PT, reserva EN) numa requisição só.
    val wanted = (entityIds("P178") + entityIds("P123") + entityIds("P136")).distinct()
    val labels = mutableMapOf<String, String>()
    if (wanted.isNotEmpty()) {
      val ids = wanted.joinToString("|")
      val linked = getJson("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$ids&props=labels&languages=pt|en&format=json")
      val entities = linked?.optJSONObject("entities")
      for (entityId in wanted) {
        val entityLabels = entities?.optJSONObject(entityId)?.optJSONObject("labels")
        val label = entityLabels?.optJSONObject("pt")?.optString("value")?.takeIf { it.isNotBlank() }
          ?: entityLabels?.optJSONObject("en")?.optString("value")?.takeIf { it.isNotBlank() }
        if (label != null) labels[entityId] = label
      }
    }

    // Lançamento: prefere a data qualificada com plataforma Xbox
    // (qualificador P400); sem ela, a data mais antiga registrada.
    var xboxRelease: String? = null
    var earliest: String? = null
    val releases = claims.optJSONArray("P577")
    if (releases != null) {
      for (i in 0 until releases.length()) {
        val claim = releases.optJSONObject(i) ?: continue
        val time = claim.optJSONObject("mainsnak")?.optJSONObject("datavalue")
          ?.optJSONObject("value")?.optString("time")?.removePrefix("+")?.take(10)
          ?.takeIf { it.length == 10 } ?: continue
        if (earliest == null || time < earliest) earliest = time
        val platformQualifiers = claim.optJSONObject("qualifiers")?.optJSONArray("P400")
        if (platformQualifiers != null) {
          for (q in 0 until platformQualifiers.length()) {
            val platformId = platformQualifiers.optJSONObject(q)?.optJSONObject("datavalue")
              ?.optJSONObject("value")?.optString("id")
            // Q13219 = Xbox (console original).
            if (platformId == "Q13219" && (xboxRelease == null || time < xboxRelease)) xboxRelease = time
          }
        }
      }
    }

    return WikidataInfo(
      developer = entityIds("P178").mapNotNull { labels[it] }.joinToString(", ").ifBlank { null },
      publisher = entityIds("P123").mapNotNull { labels[it] }.joinToString(", ").ifBlank { null },
      release = earliest?.let(::formatDate),
      xboxRelease = xboxRelease?.let(::formatDate),
      genres = entityIds("P136").mapNotNull { labels[it] },
    )
  }

  private fun formatDate(iso: String): String {
    val parts = iso.split("-")
    if (parts.size != 3) return iso
    val (year, month, day) = parts
    return if (month == "00" || day == "00") year else "$day/$month/$year"
  }

  // ---------- Steam (só texto complementar, título exato) ----------

  private data class SteamSupplement(val description: String, val genres: List<String>, val rating: String?)

  private fun steamSupplement(title: String): SteamSupplement? {
    val query = URLEncoder.encode(title, "UTF-8")
    val items = getJson("https://store.steampowered.com/api/storesearch/?term=$query&l=brazilian&cc=br")
      ?.optJSONArray("items") ?: return null
    var appId: String? = null
    for (i in 0 until items.length()) {
      val item = items.optJSONObject(i) ?: continue
      if (normalize(item.optString("name")) == normalize(title)) {
        appId = item.optLong("id").takeIf { it > 0 }?.toString()
        break
      }
    }
    val id = appId ?: return null
    val root = getJson("https://store.steampowered.com/api/appdetails?appids=$id&l=brazilian&cc=br")
      ?.optJSONObject(id) ?: return null
    if (!root.optBoolean("success")) return null
    val data = root.optJSONObject("data") ?: return null
    if (normalize(data.optString("name")) != normalize(title)) return null
    val genres = buildList {
      val array = data.optJSONArray("genres") ?: JSONArray()
      for (i in 0 until array.length()) {
        array.optJSONObject(i)?.optString("description")?.takeIf { it.isNotBlank() }?.let(::add)
      }
    }
    return SteamSupplement(
      description = data.optString("short_description"),
      genres = genres,
      rating = data.optJSONObject("metacritic")?.optInt("score")?.takeIf { it > 0 }?.let { "$it/100 Metacritic" },
    )
  }

  // ---------- Cache em disco ----------

  private fun readDiskCache(context: Context, key: String): ArchiveGameInfo? = runCatching {
    val raw = context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return null
    val json = JSONObject(raw)
    if (System.currentTimeMillis() - json.optLong("savedAt") > CACHE_TTL_MS) return null
    ArchiveGameInfo(
      description = json.optString("description"),
      cover = json.optString("cover").takeIf { it.isNotBlank() },
      background = json.optString("background").takeIf { it.isNotBlank() },
      screenshots = json.optJSONArray("screenshots").toStringList(),
      videos = emptyList(),
      developer = json.optString("developer").takeIf { it.isNotBlank() },
      publisher = json.optString("publisher").takeIf { it.isNotBlank() },
      releaseDate = json.optString("releaseDate").takeIf { it.isNotBlank() },
      genres = json.optJSONArray("genres").toStringList(),
      rating = json.optString("rating").takeIf { it.isNotBlank() },
      platforms = "Xbox Clássico",
      sourceLabel = json.optString("sourceLabel").ifBlank { "Catálogo RespawnX" },
    )
  }.getOrNull()

  private fun writeDiskCache(context: Context, key: String, info: ArchiveGameInfo) {
    runCatching {
      val json = JSONObject()
        .put("savedAt", System.currentTimeMillis())
        .put("description", info.description)
        .put("cover", info.cover ?: "")
        .put("background", info.background ?: "")
        .put("screenshots", JSONArray(info.screenshots))
        .put("developer", info.developer ?: "")
        .put("publisher", info.publisher ?: "")
        .put("releaseDate", info.releaseDate ?: "")
        .put("genres", JSONArray(info.genres))
        .put("rating", info.rating ?: "")
        .put("sourceLabel", info.sourceLabel)
      context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE).edit().putString(key, json.toString()).apply()
    }
  }

  private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return buildList { for (i in 0 until length()) optString(i).takeIf { it.isNotBlank() }?.let(::add) }
  }

  private fun getJson(rawUrl: String): JSONObject? {
    val connection = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
      connectTimeout = 9000
      readTimeout = 12000
      instanceFollowRedirects = true
      setRequestProperty("Accept", "application/json")
      setRequestProperty("User-Agent", "RespawnX-Android/1.0 (game metadata and media)")
    }
    return try {
      if (connection.responseCode in 200..299) JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }) else null
    } catch (_: Exception) { null } finally { connection.disconnect() }
  }
}

@Composable
internal fun ArchiveGameDetailsScreen(
  game: ArchiveXboxItem,
  onBack: () -> Unit,
  isFavorite: Boolean = false,
  onToggleFavorite: (() -> Unit)? = null,
  onDownload: (() -> Unit)? = null,
) {
  GameDetailsScreen(
    title = game.title,
    yearHint = game.year,
    genreHint = game.genre,
    fallbackDescription = game.description,
    onBack = onBack,
    actions = {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onDownload != null) {
          Button(onClick = onDownload, modifier = Modifier.weight(1f)) { Text("↓  Baixar") }
        }
        if (onToggleFavorite != null) {
          OutlinedButton(onClick = onToggleFavorite, modifier = Modifier.weight(1f)) {
            Text(if (isFavorite) "♥  Favoritado" else "♡  Favoritos")
          }
        }
      }
    },
  )
}

/**
 * Ficha compartilhada (Loja archive.org e CoolROM): mesma busca por
 * título, mesmo visual. [actions] traz Baixar/Favoritar de cada loja.
 */
@Composable
internal fun GameDetailsScreen(
  title: String,
  yearHint: String? = null,
  genreHint: String? = null,
  fallbackDescription: String = "",
  extraInfo: String? = null,
  onBack: () -> Unit,
  actions: @Composable () -> Unit = {},
) {
  val context = LocalContext.current
  var info by remember(title) { mutableStateOf<ArchiveGameInfo?>(null) }
  var loading by remember(title) { mutableStateOf(true) }
  var section by remember(title) { mutableStateOf("overview") }
  var expandedImage by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(title) {
    loading = true
    info = withContext(Dispatchers.IO) {
      runCatching { ArchiveGameInfoRepository.load(context, title, yearHint, genreHint, fallbackDescription) }.getOrNull()
    }
    loading = false
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TextButton(onClick = onBack) { Text("‹ Loja") }
      Text("FICHA DO JOGO · XBOX CLÁSSICO", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
    Column(
      modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      val detailsLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
      Box(modifier = Modifier.fillMaxWidth().height(if (detailsLandscape) 190.dp else 168.dp)) {
        val hero = info?.background ?: info?.cover ?: info?.screenshots?.firstOrNull()
        if (hero != null) AsyncImage(model = hero, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.94f)))))
        Row(
          modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp),
          horizontalArrangement = Arrangement.spacedBy(14.dp),
          verticalAlignment = Alignment.Bottom,
        ) {
          if (info?.cover != null) {
            AsyncImage(model = info?.cover, contentDescription = "Capa de $title",
              modifier = Modifier.size(width = 82.dp, height = 112.dp).clip(MaterialTheme.shapes.medium),
              contentScale = ContentScale.Crop)
          } else {
            Surface(modifier = Modifier.size(width = 82.dp, height = 112.dp), color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
              Box(contentAlignment = Alignment.Center) { Text("XBOX", style = MaterialTheme.typography.titleMedium) }
            }
          }
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text("XBOX CLÁSSICO  •  ${info?.releaseDate ?: yearHint ?: "ANO NÃO IDENTIFICADO"}", color = Color.White.copy(alpha = 0.82f), style = MaterialTheme.typography.labelSmall)
            Text((info?.genres?.joinToString(" · ") ?: genreHint ?: "").uppercase(Locale.ROOT), color = Color.White, style = MaterialTheme.typography.labelMedium)
          }
        }
        if (loading) CircularProgressIndicator(modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).size(24.dp))
      }

      Column(modifier = Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        actions()
        if (!extraInfo.isNullOrBlank()) {
          Text(extraInfo, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }

      Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = section == "overview", onClick = { section = "overview" }, label = { Text("Visão geral") })
        FilterChip(selected = section == "gallery", onClick = { section = "gallery" }, label = { Text("Capturas (${info?.screenshots?.size ?: 0})") })
        FilterChip(selected = section == "videos", onClick = { section = "videos" }, label = { Text("Gameplay") })
      }

      when (section) {
        "overview" -> {
          Column(modifier = Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("SOBRE O JOGO", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text(info?.description ?: if (loading) "Buscando dados da versão Xbox Clássico…" else "Não foi possível localizar uma descrição confiável.", style = MaterialTheme.typography.bodyMedium)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
              Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("INFORMAÇÕES · XBOX CLÁSSICO", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                MetadataRow("Desenvolvedora", info?.developer ?: if (loading) "buscando…" else null)
                MetadataRow("Publicadora", info?.publisher ?: if (loading) "buscando…" else null)
                MetadataRow("Lançamento", info?.releaseDate ?: yearHint)
                MetadataRow("Gênero", info?.genres?.joinToString().takeUnless { it.isNullOrBlank() } ?: genreHint)
                MetadataRow("Plataforma", "Xbox Clássico")
                MetadataRow("Avaliação", info?.rating)
              }
            }
            val shots = info?.screenshots.orEmpty()
            if (shots.isNotEmpty()) {
              Text("CAPTURAS DA VERSÃO XBOX", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
              Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                shots.forEach { image ->
                  Card(modifier = Modifier.width(200.dp).clickable { expandedImage = image }) {
                    AsyncImage(model = image, contentDescription = "Captura de $title no Xbox Clássico",
                      modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f), contentScale = ContentScale.Crop)
                  }
                }
              }
            } else if (!loading) {
              Text("Nenhuma captura verificada da versão Xbox foi encontrada nas fontes gratuitas. Não exibimos imagens de outras plataformas como se fossem do Xbox.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Fonte: ${info?.sourceLabel ?: if (loading) "consultando" else "catálogo RespawnX"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        "gallery" -> {
          Column(modifier = Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("CAPTURAS · XBOX CLÁSSICO", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val images = (listOfNotNull(info?.cover) + info?.screenshots.orEmpty()).distinct()
            if (images.isEmpty()) {
              Text(if (loading) "Procurando capturas da versão Xbox…" else "Nenhuma captura verificada da versão Xbox foi encontrada. Não exibiremos imagens de outros jogos ou plataformas.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
              images.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  pair.forEach { image ->
                    Card(modifier = Modifier.weight(1f).clickable { expandedImage = image }) {
                      AsyncImage(model = image, contentDescription = "Imagem de $title",
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f), contentScale = ContentScale.Crop)
                    }
                  }
                  if (pair.size == 1) Box(modifier = Modifier.weight(1f))
                }
              }
            }
          }
        }
        "videos" -> {
          Column(modifier = Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("GAMEPLAY · XBOX CLÁSSICO", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Vídeos incorporáveis oficiais da versão Xbox não estão disponíveis nas fontes gratuitas sem chave. " +
              "O cartão abaixo abre a busca de gameplays da versão Xbox Clássico no YouTube, fora do RespawnX.",
              color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Card(modifier = Modifier.fillMaxWidth().clickable {
              val query = URLEncoder.encode("\"$title\" Xbox original gameplay", "UTF-8")
              runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$query"))) }
            }) {
              Column {
                val thumb = info?.screenshots?.firstOrNull() ?: info?.cover
                if (thumb != null) {
                  AsyncImage(model = thumb, contentDescription = "Gameplay de $title no Xbox Clássico",
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f), contentScale = ContentScale.Crop)
                }
                Text("▶  Assistir gameplays da versão Xbox Clássico (YouTube)", modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
              }
            }
          }
        }
      }
      OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { Text("Voltar à loja") }
      Box(modifier = Modifier.height(8.dp))
    }
  }

  expandedImage?.let { image ->
    androidx.compose.material3.AlertDialog(
      onDismissRequest = { expandedImage = null },
      confirmButton = { TextButton(onClick = { expandedImage = null }) { Text("Fechar") } },
      text = { AsyncImage(model = image, contentDescription = "Imagem ampliada", modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), contentScale = ContentScale.Fit) },
    )
  }
}

@Composable
private fun MetadataRow(label: String, value: String?) {
  if (!value.isNullOrBlank()) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
      Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(value, modifier = Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
  }
}
