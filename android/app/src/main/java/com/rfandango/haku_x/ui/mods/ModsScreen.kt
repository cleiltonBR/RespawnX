package com.rfandango.haku_x.ui.mods

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.rfandango.haku_x.R
import com.rfandango.haku_x.data.GameMods
import com.rfandango.haku_x.data.ModCatalog
import com.rfandango.haku_x.data.ModChoices
import com.rfandango.haku_x.ui.common.EmptyText
import com.rfandango.haku_x.ui.common.Hint
import com.rfandango.haku_x.ui.common.Section
import com.rfandango.haku_x.ui.common.SubScreen
import com.rfandango.haku_x.ui.common.SwitchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Mods and patches for this exact disc release, including its remote catalog. */
@Composable
fun ModsScreen(gameKey: String, title: String, onBack: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var game by remember(gameKey) { mutableStateOf(ModCatalog.load(context, gameKey)) }
  var downloading by remember(gameKey) { mutableStateOf(false) }
  var status by remember(gameKey) { mutableStateOf("") }
  val choices = remember(gameKey) { ModChoices(context, gameKey) }
  val mods = remember(gameKey) { mutableStateMapOf<String, Boolean>() }
  val cheats = remember(gameKey) { mutableStateMapOf<String, Boolean>() }

  fun refreshChoices(value: GameMods) {
    mods.clear()
    value.mods.forEach { mods[it.id] = choices.mod(it.id) }
    cheats.clear()
    value.cheats.forEach { cheats[it.name] = choices.cheat(it.name) }
  }
  androidx.compose.runtime.LaunchedEffect(gameKey) { refreshChoices(game) }
  var ipsStatus by remember(gameKey) { mutableStateOf("") }
  val pickIps = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
    if (uri != null) {
      scope.launch {
        val name = withContext(Dispatchers.IO) {
          runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
              ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
          }.getOrNull() ?: "patch.ips"
        }
        val result = withContext(Dispatchers.IO) { ModCatalog.importIps(context, gameKey, uri, name) }
        ipsStatus = result.getOrElse { it.message ?: "Não foi possível importar o patch IPS." }
        game = ModCatalog.load(context, gameKey)
        refreshChoices(game)
      }
    }
  }

  SubScreen(title = stringResource(R.string.mods_title), subtitle = title, onBack = onBack) { padding ->
    Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
      Section("Catálogo de mods e patches")
      Hint("Baixe os conteúdos publicados para esta versão exata do jogo. Os patches baixados ficam disponíveis após reiniciar o jogo.")
      TextButton(
        enabled = !downloading,
        onClick = {
          scope.launch {
            downloading = true
            status = "Consultando catálogo..."
            val result = withContext(Dispatchers.IO) { ModCatalog.download(context, gameKey) }
            game = ModCatalog.load(context, gameKey)
            refreshChoices(game)
            status = when (result) {
              ModCatalog.DownloadResult.OK -> "Download concluído. Mods e patches disponíveis."
              ModCatalog.DownloadResult.NO_CONTENT -> "Não há conteúdo publicado para esta versão do jogo."
              ModCatalog.DownloadResult.RATE_LIMITED -> "Limite de consultas do GitHub atingido (60 por hora). Tente novamente mais tarde."
              ModCatalog.DownloadResult.NETWORK_ERROR -> "Sem conexão com a internet. Verifique a rede e tente novamente."
              ModCatalog.DownloadResult.FAILED -> "O download falhou. Tente novamente."
            }
            downloading = false
          }
        },
      ) { Text(if (downloading) "Baixando..." else "Baixar / atualizar mods e patches") }
      if (status.isNotEmpty()) Text(status)
      Section("Patch IPS seu")
      Hint(
        "Importe um arquivo .ips feito para esta mesma versão do jogo: ele é aplicado sobre o " +
          "default.xbe ao iniciar e entra na lista de mods abaixo, para ligar e desligar. " +
          "Um patch de outra versão pode travar o jogo ou não fazer efeito. Se o patch pedir " +
          "truncate (mudar o tamanho do arquivo), isso é ignorado. Patch BPS não é suportado."
      )
      TextButton(onClick = { pickIps.launch(arrayOf("*/*")) }) { Text("Importar patch IPS…") }
      if (ipsStatus.isNotEmpty()) Text(ipsStatus)
      if (game.isEmpty) EmptyText("Nenhum mod ou patch disponível localmente para este jogo.")
      if (game.mods.isNotEmpty()) {
        Section(stringResource(R.string.mods_section_mods))
        Hint(stringResource(R.string.mods_mods_desc))
        for (mod in game.mods) {
          val by = if (mod.author.isNotEmpty()) stringResource(R.string.mods_by, mod.author) else ""
          SwitchItem(
            title = mod.name,
            summary = listOf(mod.description, by).filter { it.isNotEmpty() }.joinToString("\n").ifEmpty { null },
            checked = mods[mod.id] == true,
            onChange = { v -> choices.setMod(mod.id, v); mods[mod.id] = v },
          )
        }
      }
      if (game.cheats.isNotEmpty()) {
        Section(stringResource(R.string.mods_section_cheats))
        Hint(stringResource(R.string.mods_cheats_desc))
        for (cheat in game.cheats) {
          SwitchItem(
            title = cheat.name,
            summary = cheat.note.ifEmpty { null },
            checked = cheats[cheat.name] == true,
            onChange = { v -> choices.setCheat(cheat.name, v); cheats[cheat.name] = v },
          )
        }
      }
    }
  }
}
