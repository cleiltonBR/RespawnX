package com.rfandango.haku_x.ui.driver

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rfandango.haku_x.GpuDriverHelper
import com.rfandango.haku_x.GpuDriverHelper.AddError
import com.rfandango.haku_x.GpuDriverHelper.DriverMetadata
import com.rfandango.haku_x.R
import com.rfandango.haku_x.data.DeviceSpecs
import com.rfandango.haku_x.data.DriverCatalog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The GPU driver screen's state: this phone's specs, the curated catalogue with its badges
 * (DriverCatalog), the stored packages, the one in use, a change or download being made,
 * a notice. Downloading only stores a driver; selecting it is a separate tap, so several
 * drivers can be kept and swapped freely.
 */
class GpuDriverViewModel(app: Application) : AndroidViewModel(app) {
  /** One catalogue entry as the screen shows it on this phone. */
  data class CatalogItem(
    val entry: DriverCatalog.Entry,
    val verdict: DriverCatalog.Verdict,
    /** Downloaded and kept in the store. */
    val stored: Boolean,
    /** The driver in use. */
    val inUse: Boolean,
  )

  data class State(
    val specs: DeviceSpecs.Specs? = null,
    val catalog: List<CatalogItem> = emptyList(),
    /** The catalogue entry recommended for this phone, or null: system driver only. */
    val recommendedId: String? = null,
    /** Stored packages that did not come from the catalogue (added from a ZIP). */
    val drivers: List<DriverMetadata> = emptyList(),
    /** The stored package in use; null: the system driver, or one without its package (orphan). */
    val inUse: String? = null,
    /** The driver in use when its package isn't stored (brought over from the previous release). */
    val orphan: DriverMetadata? = null,
    val loading: Boolean = true,
    /** A package being unpacked, added or deleted: the list waits. */
    val busy: Boolean = false,
    /** The catalogue entry being downloaded, and how far (0..1); null: none. */
    val downloadingId: String? = null,
    val downloadProgress: Float = 0f,
    /** Confirmação do núcleo no último jogo: "loaded"/"failed"/null (ainda não carregou). */
    val loadStatus: String? = null,
  )

  private val _state = MutableStateFlow(State())
  val state: StateFlow<State> = _state
  private val _notice = MutableStateFlow<String?>(null)
  val notice: StateFlow<String?> = _notice

  init {
    GpuDriverHelper.init(app)
    viewModelScope.launch { refresh() }
  }

  fun noticeShown() {
    _notice.value = null
  }

  /** Specs, catalogue badges and the stored list read again (off the main thread). */
  private suspend fun refresh() {
    val s = withContext(Dispatchers.IO) {
      val specs = DeviceSpecs.get(getApplication())
      val catalog = DriverCatalog.sortedFor(specs).map { (entry, verdict) ->
        val stored = GpuDriverHelper.storedPackage(entry.fileName)
        CatalogItem(entry, verdict, stored != null, stored?.let { GpuDriverHelper.isInUse(it) } == true)
      }
      val catalogFiles = DriverCatalog.entries.map { it.fileName }.toSet()
      val all = GpuDriverHelper.getAvailableDrivers()
      val inUse = all.firstOrNull { d -> d.path?.let { GpuDriverHelper.isInUse(File(it)) } == true }?.path
      val active = GpuDriverHelper.getActiveDriver()
      _state.value.copy(
        specs = specs,
        catalog = catalog,
        recommendedId = DriverCatalog.recommended(specs)?.id,
        drivers = all.filter { File(it.path ?: "").name !in catalogFiles },
        inUse = inUse,
        orphan = if (inUse == null) active else null,
        loading = false,
        loadStatus = GpuDriverHelper.lastLoadStatus(),
      )
    }
    _state.value = s
  }

  private fun change(work: suspend () -> String?) {
    if (_state.value.busy || _state.value.downloadingId != null) return
    _state.update { it.copy(busy = true) }
    viewModelScope.launch {
      val notice = work()
      _state.update { it.copy(busy = false) }
      refresh()
      _notice.value = notice
    }
  }

  private fun str(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)

  fun useSystem() = change {
    withContext(Dispatchers.IO) { GpuDriverHelper.useSystemDriver() }
    str(R.string.gpu_driver_system_selected)
  }

  fun use(d: DriverMetadata) = change {
    val ok = withContext(Dispatchers.IO) { d.path?.let { GpuDriverHelper.useDriver(File(it)) } ?: false }
    if (ok) str(R.string.gpu_driver_selected, label(d)) else str(R.string.gpu_driver_err_unpack, label(d))
  }

  /** A stored catalogue driver put in use (the tap on its row / "Usar este"). */
  fun useCatalog(item: CatalogItem) = change {
    val ok = withContext(Dispatchers.IO) {
      GpuDriverHelper.storedPackage(item.entry.fileName)?.let { GpuDriverHelper.useDriver(it) } ?: false
    }
    if (ok) str(R.string.gpu_driver_selected, item.entry.title)
    else str(R.string.gpu_driver_err_unpack, item.entry.title)
  }

  /** A catalogue driver downloaded and kept in the store, not put in use. */
  fun download(item: CatalogItem) {
    if (_state.value.busy || _state.value.downloadingId != null || !item.verdict.usable) return
    _state.update { it.copy(downloadingId = item.entry.id, downloadProgress = 0f) }
    viewModelScope.launch {
      val result = DriverCatalog.download(getApplication(), item.entry) { downloaded, total ->
        val fraction = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
        _state.update { it.copy(downloadProgress = fraction) }
      }
      _state.update { it.copy(downloadingId = null, downloadProgress = 0f) }
      refresh()
      _notice.value = when (result.error) {
        null -> str(R.string.gpu_driver_download_done, item.entry.title)
        DriverCatalog.DownloadError.NETWORK -> str(R.string.gpu_driver_err_download_network, item.entry.title)
        DriverCatalog.DownloadError.CHECKSUM -> str(R.string.gpu_driver_err_download_checksum, item.entry.title)
        DriverCatalog.DownloadError.NOT_A_DRIVER ->
          str(R.string.gpu_driver_err_download_not_driver, item.entry.title)
        DriverCatalog.DownloadError.API ->
          str(R.string.gpu_driver_err_api, item.entry.minApi, android.os.Build.VERSION.SDK_INT)
      }
    }
  }

  /** A stored catalogue driver deleted (back to the system driver if it was in use). */
  fun deleteCatalog(item: CatalogItem) = change {
    val wasInUse = withContext(Dispatchers.IO) {
      GpuDriverHelper.storedPackage(item.entry.fileName)?.let { GpuDriverHelper.deleteDriver(it) } ?: false
    }
    str(
      if (wasInUse) R.string.gpu_driver_deleted_in_use else R.string.gpu_driver_deleted,
      item.entry.title,
    )
  }

  fun add(uri: Uri) = change {
    val r = withContext(Dispatchers.IO) { GpuDriverHelper.addDriver(getApplication(), uri) }
    val name = r.driver?.let(::label) ?: ""
    when (r.error) {
      null -> str(R.string.gpu_driver_added, name)
      AddError.UNREADABLE -> str(R.string.gpu_driver_err_unreadable)
      AddError.NOT_A_DRIVER -> str(R.string.gpu_driver_err_not_driver)
      AddError.NO_LIBRARY -> str(R.string.gpu_driver_err_no_library)
      AddError.API -> str(R.string.gpu_driver_err_api, r.driver?.minApi ?: 0, android.os.Build.VERSION.SDK_INT)
      AddError.UNPACK -> str(R.string.gpu_driver_err_unpack, name)
    }
  }

  fun delete(d: DriverMetadata) = change {
    val wasInUse = withContext(Dispatchers.IO) { d.path?.let { GpuDriverHelper.deleteDriver(File(it)) } ?: false }
    str(if (wasInUse) R.string.gpu_driver_deleted_in_use else R.string.gpu_driver_deleted, label(d))
  }

  /** The driver in use without its package: back to the system driver, the unpacked copy gone. */
  fun deleteOrphan() = change {
    val name = _state.value.orphan?.let(::label) ?: ""
    withContext(Dispatchers.IO) { GpuDriverHelper.useSystemDriver() }
    str(R.string.gpu_driver_deleted_in_use, name)
  }

  companion object {
    /** A driver's name, else its package's file name. */
    fun label(d: DriverMetadata) = d.name ?: File(d.path ?: "").nameWithoutExtension
  }
}
