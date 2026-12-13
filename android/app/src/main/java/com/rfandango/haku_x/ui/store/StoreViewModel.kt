package com.rfandango.haku_x.ui.store

import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.rfandango.haku_x.data.store.ArchiveDownloadOption
import com.rfandango.haku_x.data.store.ArchiveXboxItem
import com.rfandango.haku_x.data.store.CoolRomFileInfo
import com.rfandango.haku_x.data.store.CoolRomGame
import com.rfandango.haku_x.data.store.TorrentDownloadManager
import java.io.File
import kotlinx.coroutines.Job

/**
 * Estado de navegação de TODAS as superfícies da Loja (catálogo
 * archive.org, CoolROM, MiNERVA, Torrents P2P e Importar link).
 *
 * Antes esse estado vivia em `remember` dentro de cada tela: trocar de
 * aba da Loja, abrir a ficha, confirmar a pasta/contagem do download,
 * ir para Downloads ou trocar de aba na navegação inferior desmontava a
 * tela e tudo voltava do zero (letra A, busca vazia, grade no topo e
 * catálogo recarregado da rede).
 *
 * Agora o estado mora neste ViewModel, escopado à entrada "store" da
 * navegação: sobrevive à troca de aba interna, à ficha, aos diálogos, à
 * ida e volta de Downloads, à troca de aba principal (com saveState na
 * navegação) e à rotação. Os campos primitivos (aba, letra, buscas,
 * filtros e posição de rolagem) também vão para o SavedStateHandle,
 * então após morte do processo a Loja reabre no mesmo lugar e só
 * recarrega os dados daquela letra/busca — nunca do início.
 */
internal enum class CoolRomPrepTarget { HAKUX, EXTERNAL }

internal data class CoolRomPrepState(
  val game: CoolRomGame,
  val target: CoolRomPrepTarget,
  val secondsLeft: Int,
  val session: Int,
)

class StoreViewModel(private val saved: SavedStateHandle) : ViewModel() {

  // ---- Aba interna da Loja -------------------------------------------------
  var selectedStoreTab: String by savedState("tab", "catalog")
  var coolRomOpenFavorites: Boolean by mutableStateOf(false)

  // ---- Catálogo archive.org ------------------------------------------------
  var archiveQuery: String by savedState("archive_query", "")
  var archiveLoadedQuery: String by savedState("archive_loaded_query", "")
  var archiveGenre: String by savedState("archive_genre", "Todos")
  var archiveFavoritesOnly: Boolean by savedState("archive_favorites_only", false)
  var archiveAlphabetical: Boolean by savedState("archive_alphabetical", false)
  var archiveResults: List<ArchiveXboxItem> by mutableStateOf(emptyList())
  var archiveMessage: String by mutableStateOf("Carregando biblioteca online do Xbox Clássico…")
  var archiveLoading: Boolean by mutableStateOf(false)
  var archiveCheckingId: String? by mutableStateOf(null)
  var archiveCurrentPage: Int by mutableStateOf(0)
  var archiveHasMore: Boolean by mutableStateOf(true)
  var archiveLoadedOnce: Boolean by mutableStateOf(false)
  var archiveFavorites: Set<String> by mutableStateOf(emptySet())
  var archiveFavoritesLoaded: Boolean by mutableStateOf(false)
  var archiveDetailsGame: ArchiveXboxItem? by mutableStateOf(null)
  var archiveSelectedGame: ArchiveXboxItem? by mutableStateOf(null)
  var archiveOptions: List<ArchiveDownloadOption> by mutableStateOf(emptyList())
  var archiveSelectedOption: ArchiveDownloadOption? by mutableStateOf(null)
  val archiveGridState: LazyGridState = LazyGridState(
    firstVisibleItemIndex = saved["archive_grid_index"] ?: 0,
    firstVisibleItemScrollOffset = saved["archive_grid_offset"] ?: 0,
  )
  val archiveChipScrollState: ScrollState = ScrollState(0)

  // ---- CoolROM -------------------------------------------------------------
  var coolRomQuery: String by savedState("coolrom_query", "")
  var coolRomLetter: String by savedState("coolrom_letter", "a")
  var coolRomSearchTerm: String by savedState("coolrom_search", "")
  var coolRomFavoritesOnly: Boolean by savedState("coolrom_favorites_only", false)
  var coolRomGames: List<CoolRomGame> by mutableStateOf(emptyList())
  var coolRomMessage: String by mutableStateOf("Carregando catálogo do CoolROM…")
  var coolRomError: String? by mutableStateOf(null)
  var coolRomLoading: Boolean by mutableStateOf(false)
  var coolRomLoadedOnce: Boolean by mutableStateOf(false)
  var coolRomFavorites: Set<String> by mutableStateOf(emptySet())
  var coolRomFavoritesLoaded: Boolean by mutableStateOf(false)
  var coolRomFavoriteGames: List<CoolRomGame> by mutableStateOf(emptyList())
  var coolRomUnresolvedFavoriteIds: Set<String> by mutableStateOf(emptySet())
  var coolRomFavoritesLoading: Boolean by mutableStateOf(false)
  var coolRomFavoritesLoadedOnce: Boolean by mutableStateOf(false)
  val coolRomFavoriteResolveAttempted: MutableSet<String> = mutableSetOf()
  var coolRomFavoritesJob: Job? by mutableStateOf(null)
  var coolRomLoadJob: Job? by mutableStateOf(null)
  var coolRomDetailsGame: CoolRomGame? by mutableStateOf(null)
  var coolRomFileInfo: CoolRomFileInfo? by mutableStateOf(null)
  var coolRomPendingGame: CoolRomGame? by mutableStateOf(null)
  var coolRomFolderError: String? by mutableStateOf(null)
  var coolRomPrepError: String? by mutableStateOf(null)
  var coolRomDownloadFolder: Uri? by mutableStateOf(null)
  // Preparação do download CoolROM (contagem): no ViewModel para a
  // rotação/troca de aba não cancelar a espera do link.
  internal var coolRomPrep: CoolRomPrepState? by mutableStateOf(null)
  var coolRomPrepPageReady: Boolean by mutableStateOf(false)
  var coolRomPrepFinished: Boolean by mutableStateOf(false)
  var coolRomPrepJob: Job? by mutableStateOf(null)
  var coolRomPrepSession: Int by mutableStateOf(0)
  val coolRomCoverCache: MutableMap<String, Boolean> = mutableMapOf()
  val coolRomGridState: LazyGridState = LazyGridState(
    firstVisibleItemIndex = saved["coolrom_grid_index"] ?: 0,
    firstVisibleItemScrollOffset = saved["coolrom_grid_offset"] ?: 0,
  )
  val coolRomFavoritesGridState: LazyGridState = LazyGridState(
    firstVisibleItemIndex = saved["coolrom_fav_grid_index"] ?: 0,
    firstVisibleItemScrollOffset = saved["coolrom_fav_grid_offset"] ?: 0,
  )
  val coolRomChipScrollState: ScrollState = ScrollState(0)

  // ---- MiNERVA (WebView) ---------------------------------------------------
  var minervaMessage: String by mutableStateOf("Catálogo Redump · Microsoft Xbox")
  var minervaAvailableFiles: List<TorrentDownloadManager.TorrentFileEntry> by mutableStateOf(emptyList())
  var minervaSelectedIndices: Set<Int> by mutableStateOf(emptySet())
  var minervaPendingTorrent: File? by mutableStateOf(null)
  var minervaSelecting: Boolean by mutableStateOf(false)
  var minervaBusy: Boolean by mutableStateOf(false)
  var minervaUrl: String by savedState("minerva_url", "")
  var minervaScrollY: Int by savedState("minerva_scroll", 0)
  var minervaWebState: Bundle? = null
  val minervaSelectionListState: LazyListState = LazyListState()

  // ---- Torrents P2P --------------------------------------------------------
  var torrentMagnet: String by savedState("torrent_magnet", "")
  var torrentMessage: String by mutableStateOf("Adicione um magnet ou selecione um arquivo .torrent.")
  var torrentBusy: Boolean by mutableStateOf(false)
  val torrentListState: LazyListState = LazyListState(
    firstVisibleItemIndex = saved["torrent_list_index"] ?: 0,
    firstVisibleItemScrollOffset = saved["torrent_list_offset"] ?: 0,
  )

  // ---- Importar link (WebView) ---------------------------------------------
  var customUrl: String by savedState("custom_url", "")
  var customActiveUrl: String by savedState("custom_active_url", "")
  var customPageError: String? by mutableStateOf(null)
  var customScrollY: Int by savedState("custom_scroll", 0)
  var customWebState: Bundle? = null

  /** Grava a posição de uma grade/lista para morte do processo. */
  fun saveScrollPosition(key: String, index: Int, offset: Int) {
    saved["${key}_index"] = index
    saved["${key}_offset"] = offset
  }

  /** Campo primitivo espelhado no SavedStateHandle (morte do processo). */
  private fun <T> savedState(key: String, initial: T) = object : kotlin.properties.ReadWriteProperty<Any?, T> {
    private var value: T by mutableStateOf(saved[key] ?: initial)
    override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): T = value
    override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, newValue: T) {
      value = newValue
      saved[key] = newValue
    }
  }
}
