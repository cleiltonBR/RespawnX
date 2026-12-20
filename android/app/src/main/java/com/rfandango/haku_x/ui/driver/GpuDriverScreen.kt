package com.rfandango.haku_x.ui.driver

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rfandango.haku_x.GpuDriverHelper.DriverMetadata
import com.rfandango.haku_x.R
import com.rfandango.haku_x.data.DeviceSpecs
import com.rfandango.haku_x.data.DriverCatalog
import com.rfandango.haku_x.ui.common.ActionItem
import com.rfandango.haku_x.ui.common.ConfirmDialog
import com.rfandango.haku_x.ui.common.DeleteButton
import com.rfandango.haku_x.ui.common.Hint
import com.rfandango.haku_x.ui.common.NoticeEffect
import com.rfandango.haku_x.ui.common.Section
import com.rfandango.haku_x.ui.common.SubScreen
import java.util.Locale

/**
 * The Vulkan driver the Xbox's GPU runs on: this phone's specs and what is recommended for
 * it, the curated catalogue to download from (each entry badged Recomendado / Compatível /
 * Experimental / Incompatível for this phone, with its reason), the phone's own driver,
 * packages added from a ZIP, each removable. Several drivers can be kept stored; tapping
 * a stored one puts it in use. The choice is read at game start.
 */
@Composable
fun GpuDriverScreen(onBack: () -> Unit, vm: GpuDriverViewModel = viewModel()) {
  val s by vm.state.collectAsStateWithLifecycle()
  val notice by vm.notice.collectAsStateWithLifecycle()
  val snackbar = remember { SnackbarHostState() }
  var deleting by remember { mutableStateOf<DriverMetadata?>(null) }
  var deletingCatalog by remember { mutableStateOf<GpuDriverViewModel.CatalogItem?>(null) }
  var deletingOrphan by remember { mutableStateOf(false) }
  NoticeEffect(snackbar, notice, vm::noticeShown)
  val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
    if (uri != null) vm.add(uri)
  }
  val enabled = !s.loading && !s.busy && s.downloadingId == null

  SubScreen(title = stringResource(R.string.settings_gpu_driver_title), onBack = onBack, snackbar = snackbar) { padding ->
    Column(Modifier.padding(padding).fillMaxSize()) {
      // the list waits while a package is unpacked, added or deleted
      Box(Modifier.fillMaxWidth().height(4.dp)) {
        if (s.loading || s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
      }
      Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Hint(stringResource(R.string.gpu_driver_desc))
        s.specs?.let { specs ->
          Section(stringResource(R.string.gpu_driver_specs_section))
          SpecsBlock(specs)
          val recommended = s.catalog.firstOrNull { it.entry.id == s.recommendedId }
          Hint(
            if (recommended != null) {
              stringResource(R.string.gpu_driver_recommended_summary, recommended.entry.title)
            } else {
              stringResource(R.string.gpu_driver_recommended_none)
            },
          )
        }
        Section(stringResource(R.string.gpu_driver_section))
        if (s.inUse != null || s.orphan != null) {
          Hint(when (s.loadStatus) {
            "loaded" -> "Driver selecionado e carregado com sucesso no último jogo."
            "failed" -> "Atenção: o driver selecionado não carregou no último jogo e o do sistema foi usado."
            else -> "Driver selecionado. Ele carrega ao abrir um jogo; o pacote fica guardado na pasta de dados e a cópia ativa na pasta privada do aplicativo."
          })
        }
        DriverRow(
          title = stringResource(R.string.gpu_driver_system_choice),
          detail = stringResource(R.string.gpu_driver_system_desc),
          selected = !s.loading && s.inUse == null && s.orphan == null,
          enabled = enabled,
          onSelect = vm::useSystem,
          onDelete = null,
        )
        s.orphan?.let { o ->
          DriverRow(
            title = GpuDriverViewModel.label(o),
            detail = (listOfNotNull(details(o)) + stringResource(R.string.gpu_driver_no_package)).joinToString("\n"),
            selected = true,
            enabled = enabled,
            onSelect = {},
            onDelete = { deletingOrphan = true },
          )
        }
        if (s.catalog.isNotEmpty()) {
          Section(stringResource(R.string.gpu_driver_catalog_section))
          Hint(stringResource(R.string.gpu_driver_catalog_desc))
          for (item in s.catalog) {
            CatalogRow(
              item = item,
              downloading = s.downloadingId == item.entry.id,
              progress = s.downloadProgress,
              enabled = enabled,
              onDownload = { vm.download(item) },
              onUse = { if (!item.inUse) vm.useCatalog(item) },
              onDelete = { deletingCatalog = item },
            )
          }
        }
        if (s.drivers.isNotEmpty()) {
          Section(stringResource(R.string.gpu_driver_stored_section))
          for (d in s.drivers) {
            DriverRow(
              title = GpuDriverViewModel.label(d),
              detail = details(d),
              selected = d.path == s.inUse,
              enabled = enabled,
              onSelect = { if (d.path != s.inUse) vm.use(d) },
              onDelete = { deleting = d },
            )
          }
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        ActionItem(
          title = stringResource(R.string.gpu_driver_add),
          summary = stringResource(R.string.gpu_driver_add_desc),
          icon = Icons.Filled.Add,
          enabled = enabled,
        ) {
          pickZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
      }
    }
  }

  deleting?.let { d ->
    val name = GpuDriverViewModel.label(d)
    ConfirmDialog(
      title = stringResource(R.string.gpu_driver_delete),
      text = stringResource(
        if (d.path == s.inUse) R.string.gpu_driver_delete_text_in_use else R.string.gpu_driver_delete_text, name,
      ),
      confirm = stringResource(R.string.common_delete),
      onConfirm = { deleting = null; vm.delete(d) },
      onDismiss = { deleting = null },
    )
  }
  deletingCatalog?.let { item ->
    ConfirmDialog(
      title = stringResource(R.string.gpu_driver_delete),
      text = stringResource(
        if (item.inUse) R.string.gpu_driver_delete_text_in_use else R.string.gpu_driver_delete_text,
        item.entry.title,
      ),
      confirm = stringResource(R.string.common_delete),
      onConfirm = { deletingCatalog = null; vm.deleteCatalog(item) },
      onDismiss = { deletingCatalog = null },
    )
  }
  if (deletingOrphan) {
    ConfirmDialog(
      title = stringResource(R.string.gpu_driver_delete),
      text = stringResource(R.string.gpu_driver_delete_text_in_use, s.orphan?.let(GpuDriverViewModel::label) ?: ""),
      confirm = stringResource(R.string.common_delete),
      onConfirm = { deletingOrphan = false; vm.deleteOrphan() },
      onDismiss = { deletingOrphan = false },
    )
  }
}

/** This phone, line by line: only what was actually detected. */
@Composable
private fun SpecsBlock(specs: DeviceSpecs.Specs) {
  val lines = mutableListOf<String>()
  lines += stringResource(
    R.string.gpu_driver_spec_phone,
    listOf(specs.manufacturer, specs.model).filter { it.isNotBlank() }.joinToString(" "),
  )
  specs.soc?.let { lines += stringResource(R.string.gpu_driver_spec_soc, it) }
  lines += specs.gpuLabel?.let { stringResource(R.string.gpu_driver_spec_gpu, it) }
    ?: stringResource(R.string.gpu_driver_spec_gpu_unknown)
  lines += stringResource(R.string.gpu_driver_spec_android, specs.androidRelease, specs.sdkInt)
  if (specs.ramBytes > 0) {
    lines += stringResource(R.string.gpu_driver_spec_ram, formatGb(specs.ramBytes))
  }
  if (specs.displayWidth > 0 && specs.displayHeight > 0) {
    lines += if (specs.refreshHz > 0) {
      stringResource(R.string.gpu_driver_spec_screen_hz, specs.displayWidth, specs.displayHeight, specs.refreshHz)
    } else {
      stringResource(R.string.gpu_driver_spec_screen, specs.displayWidth, specs.displayHeight)
    }
  }
  specs.vulkanVersion?.let { lines += stringResource(R.string.gpu_driver_spec_vulkan, it) }
  specs.glesVersion?.let { lines += stringResource(R.string.gpu_driver_spec_gles, it) }
  Hint(lines.joinToString("\n"))
}

private fun formatGb(bytes: Long): String =
  String.format(Locale("pt", "BR"), "%.1f GB", bytes / 1_000_000_000.0)

/**
 * One catalogue driver: its badge and reason for this phone, and the action that acts —
 * Baixar (downloads and stores), then tapping the row or "Usar este" puts it in use.
 * Incompatible entries are dimmed and offer no download.
 */
@Composable
private fun CatalogRow(
  item: GpuDriverViewModel.CatalogItem,
  downloading: Boolean,
  progress: Float,
  enabled: Boolean,
  onDownload: () -> Unit,
  onUse: () -> Unit,
  onDelete: () -> Unit,
) {
  val entry = item.entry
  val usable = item.verdict.usable
  Column(
    Modifier
      .fillMaxWidth()
      .alpha(if (usable) 1f else 0.55f)
      .selectable(
        selected = item.inUse,
        enabled = enabled && usable && item.stored,
        role = Role.RadioButton,
        onClick = onUse,
      )
      .padding(horizontal = 16.dp, vertical = 8.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      RadioButton(selected = item.inUse, onClick = null, enabled = enabled && usable && item.stored)
      Spacer(Modifier.width(8.dp))
      Text(entry.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
      BadgeChip(item.verdict.badge)
    }
    Text(
      entry.description,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(start = 48.dp, top = 2.dp),
    )
    Text(
      reasonText(item.verdict),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(start = 48.dp, top = 2.dp),
    )
    Text(
      listOf(
        stringResource(R.string.gpu_driver_by, entry.provider),
        stringResource(R.string.gpu_driver_size_mb, formatMb(entry.sizeBytes)),
        when {
          item.inUse -> stringResource(R.string.gpu_driver_in_use)
          item.stored -> stringResource(R.string.gpu_driver_downloaded)
          else -> null
        },
      ).filterNotNull().joinToString(" · "),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(start = 48.dp, top = 2.dp),
    )
    if (downloading) {
      LinearProgressIndicator(
        progress = { progress },
        modifier = Modifier.fillMaxWidth().padding(start = 48.dp, top = 8.dp),
      )
      Text(
        stringResource(R.string.gpu_driver_downloading, (progress * 100).toInt()),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(start = 48.dp, top = 4.dp),
      )
    } else if (usable) {
      Row(
        Modifier.padding(start = 48.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (!item.stored) {
          Button(onClick = onDownload, enabled = enabled) {
            Text(stringResource(R.string.gpu_driver_download))
          }
        } else if (!item.inUse) {
          OutlinedButton(onClick = onUse, enabled = enabled) {
            Text(stringResource(R.string.gpu_driver_use))
          }
        }
        if (item.stored) {
          Spacer(Modifier.width(8.dp))
          DeleteButton(onClick = onDelete, enabled = enabled)
        }
      }
    }
  }
}

private fun formatMb(bytes: Long): String =
  String.format(Locale("pt", "BR"), "%.1f", bytes / 1_000_000.0)

/** The badge pill: Recomendado / Compatível / Experimental / Incompatível. */
@Composable
private fun BadgeChip(badge: DriverCatalog.Badge) {
  val (label, container, content) = when (badge) {
    DriverCatalog.Badge.RECOMMENDED -> Triple(
      R.string.gpu_driver_badge_recommended,
      MaterialTheme.colorScheme.primaryContainer,
      MaterialTheme.colorScheme.onPrimaryContainer,
    )
    DriverCatalog.Badge.COMPATIBLE -> Triple(
      R.string.gpu_driver_badge_compatible,
      MaterialTheme.colorScheme.secondaryContainer,
      MaterialTheme.colorScheme.onSecondaryContainer,
    )
    DriverCatalog.Badge.EXPERIMENTAL -> Triple(
      R.string.gpu_driver_badge_experimental,
      MaterialTheme.colorScheme.tertiaryContainer,
      MaterialTheme.colorScheme.onTertiaryContainer,
    )
    DriverCatalog.Badge.INCOMPATIBLE -> Triple(
      R.string.gpu_driver_badge_incompatible,
      MaterialTheme.colorScheme.errorContainer,
      MaterialTheme.colorScheme.onErrorContainer,
    )
  }
  Text(
    stringResource(label),
    style = MaterialTheme.typography.labelSmall,
    color = content,
    modifier = Modifier
      .clip(RoundedCornerShape(50))
      .background(container)
      .padding(horizontal = 8.dp, vertical = 3.dp),
  )
}

/** The verdict's reason as its PT-BR sentence. */
@Composable
private fun reasonText(verdict: DriverCatalog.Verdict): String = stringResource(
  when (verdict.reason) {
    DriverCatalog.Reason.RECOMMENDED_MAIN -> R.string.gpu_driver_reason_recommended_main
    DriverCatalog.Reason.RECOMMENDED_GEN8 -> R.string.gpu_driver_reason_recommended_gen8
    DriverCatalog.Reason.RECOMMENDED_ONEUI -> R.string.gpu_driver_reason_recommended_oneui
    DriverCatalog.Reason.RECOMMENDED_ONLY_COVER -> R.string.gpu_driver_reason_recommended_only_cover
    DriverCatalog.Reason.COMPATIBLE_ALTERNATIVE -> R.string.gpu_driver_reason_compatible_alternative
    DriverCatalog.Reason.COMPATIBLE_GMEM -> R.string.gpu_driver_reason_compatible_gmem
    DriverCatalog.Reason.COMPATIBLE_NOT_ONEUI -> R.string.gpu_driver_reason_compatible_not_oneui
    DriverCatalog.Reason.EXPERIMENTAL_PATCHED -> R.string.gpu_driver_reason_experimental_patched
    DriverCatalog.Reason.EXPERIMENTAL_A8XX_BETA -> R.string.gpu_driver_reason_experimental_a8xx_beta
    DriverCatalog.Reason.EXPERIMENTAL_NEWER_MESA -> R.string.gpu_driver_reason_experimental_newer_mesa
    DriverCatalog.Reason.EXPERIMENTAL_UNKNOWN_MODEL -> R.string.gpu_driver_reason_experimental_unknown_model
    DriverCatalog.Reason.INCOMPATIBLE_WRONG_GPU -> R.string.gpu_driver_reason_incompatible_wrong_gpu
    DriverCatalog.Reason.INCOMPATIBLE_WRONG_GENERATION -> R.string.gpu_driver_reason_incompatible_wrong_generation
    DriverCatalog.Reason.INCOMPATIBLE_MODEL_NOT_LISTED -> R.string.gpu_driver_reason_incompatible_model_not_listed
    DriverCatalog.Reason.INCOMPATIBLE_MIN_API -> R.string.gpu_driver_reason_incompatible_min_api
    DriverCatalog.Reason.INCOMPATIBLE_NO_CUSTOM_DRIVER -> R.string.gpu_driver_reason_incompatible_no_custom
  },
  verdict.arg,
)

/** A driver's description, then its version, vendor and author, as its package names them; null: none. */
@Composable
private fun details(d: DriverMetadata): String? {
  val parts = listOfNotNull(
    d.driverVersion?.let { stringResource(R.string.gpu_driver_version, it) },
    d.vendor,
    d.author?.let { stringResource(R.string.gpu_driver_by, it) },
  )
  val line = parts.joinToString(" · ").ifEmpty { null }
  return listOfNotNull(d.description, line).joinToString("\n").ifEmpty { null }
}

/** One driver: picked with its radio button (the one in use marked), deleted with its button. */
@Composable
private fun DriverRow(
  title: String,
  detail: String?,
  selected: Boolean,
  enabled: Boolean,
  onSelect: () -> Unit,
  onDelete: (() -> Unit)?,
) {
  ListItem(
    headlineContent = { Text(title) },
    supportingContent = detail?.let { { Text(it) } },
    leadingContent = { RadioButton(selected = selected, onClick = null, enabled = enabled) },
    trailingContent = onDelete?.let { { DeleteButton(onClick = it, enabled = enabled) } },
    colors = ListItemDefaults.colors(),
    modifier = Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
  )
}
