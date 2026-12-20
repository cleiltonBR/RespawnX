package com.rfandango.haku_x.data

import android.content.Context
import android.util.Log
import com.rfandango.haku_x.GpuDriverHelper
import com.rfandango.haku_x.data.DeviceSpecs.GpuVendor
import com.rfandango.haku_x.data.DeviceSpecs.Specs
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * The curated catalogue of custom Vulkan drivers the driver screen offers for download:
 * Turnip (Mesa, for Adreno) from StevenMXZ and K11MCH1, malisx2 and PanVK (Mesa, for Mali)
 * from bmdhacks and JimVulkan. Only open-source Mesa drivers are listed — the proprietary
 * Qualcomm/Arm drivers those same pages republish are never offered for automatic download
 * (manual ZIP import stays available for whatever the person brings).
 *
 * Every entry is pinned to one known release asset: the download URL, size and SHA-256 below
 * were taken from the GitHub API (and each package's meta.json read) on 2026-12-20, so a
 * broken or replaced upstream release cannot silently reach the phone — the download is
 * checked against the pinned digest and refused when it differs. Updating the catalogue
 * means re-pinning a newer known-good release here, never "always the latest".
 *
 * A package's meta.json does not declare which GPUs it supports, so compatibility comes
 * from the rules in [verdict]: the phone's GPU family/model (DeviceSpecs), the entry's
 * variant and the Android level it needs. Each entry gets a badge — Recomendado,
 * Compatível, Experimental or Incompatível — always with its reason, and the person picks
 * freely among the usable ones; the recommended one is a highlight, never forced.
 */
object DriverCatalog {
  private const val TAG = "DriverCatalog"
  private const val TIMEOUT_MS = 20_000

  enum class Badge { RECOMMENDED, COMPATIBLE, EXPERIMENTAL, INCOMPATIBLE }

  /** Why an entry got its badge; the screen turns each into its PT-BR sentence. */
  enum class Reason {
    /** Newest stable build of the main source for this GPU family. */
    RECOMMENDED_MAIN,
    /** The Gen8 build, made for Adreno 8xx. */
    RECOMMENDED_GEN8,
    /** The OneUI variant, made for Samsung's driver bug. */
    RECOMMENDED_ONEUI,
    /** The only catalogue driver covering this Mali model. */
    RECOMMENDED_ONLY_COVER,
    /** Same family, alternative/older build. */
    COMPATIBLE_ALTERNATIVE,
    /** The Gmem variant K11MCH1 points Adreno 710/720 at. */
    COMPATIBLE_GMEM,
    /** A Samsung phone: usable, but the OneUI variant is the one made for it. */
    COMPATIBLE_NOT_ONEUI,
    /** Patched/beta build: may fix one game and break another. */
    EXPERIMENTAL_PATCHED,
    /** K11MCH1's a8xx support, declared very beta by its author. */
    EXPERIMENTAL_A8XX_BETA,
    /** Newer Mesa development build (PanVK), less tested than the recommended one. */
    EXPERIMENTAL_NEWER_MESA,
    /** The GPU model could not be identified, so fit cannot be confirmed. */
    EXPERIMENTAL_UNKNOWN_MODEL,
    /** Turnip on a Mali phone, PanVK on an Adreno one, and the like. */
    INCOMPATIBLE_WRONG_GPU,
    /** Right family, wrong generation/variant for this model. */
    INCOMPATIBLE_WRONG_GENERATION,
    /** This Mali model is not in the driver's supported list. */
    INCOMPATIBLE_MODEL_NOT_LISTED,
    /** Needs a newer Android than this phone has (arg: the API level needed). */
    INCOMPATIBLE_MIN_API,
    /** No custom driver can be loaded on this GPU at all. */
    INCOMPATIBLE_NO_CUSTOM_DRIVER,
  }

  data class Verdict(val badge: Badge, val reason: Reason, val arg: Int = 0) {
    val usable: Boolean get() = badge != Badge.INCOMPATIBLE
  }

  /** Which variant of its provider's build an entry is; the verdict rules key off it. */
  enum class Variant {
    /** StevenMXZ Unified: Adreno 6xx/7xx/8xx in one package. */
    UNIFIED,
    /** StevenMXZ standard build: Adreno 6xx/7xx. */
    STANDARD,
    /** StevenMXZ OneUI: Samsung phones. */
    ONEUI,
    /** StevenMXZ Gen8: Adreno 8xx. */
    GEN8,
    /** StevenMXZ Gen8 patched: Adreno 8xx, experimental patches. */
    GEN8_PATCHED,
    /** StevenMXZ R4-patch: Adreno 7xx gen1 workarounds, experimental. */
    A7XX_PATCHED,
    /** K11MCH1 standard/Gmem/Sysmem: Adreno 6xx/7xx. */
    K11_STANDARD,
    K11_GMEM,
    K11_SYSMEM,
    /** K11MCH1 a8xx: Adreno 8xx, very beta. */
    K11_A8XX,
    /** malisx2 (latest pinned / previous pinned). */
    MALISX2,
    MALISX2_PREVIOUS,
    /** JimVulkan PanVK (latest pinned / previous pinned). */
    PANVK,
    PANVK_PREVIOUS,
  }

  data class Entry(
    val id: String,
    /** Shown name, e.g. "Turnip v27.0.0 R4 — Unified". */
    val title: String,
    /** "StevenMXZ", "K11MCH1", "malisx2 (bmdhacks)", "JimVulkan". */
    val provider: String,
    /** What it is, in PT-BR, one or two lines. */
    val description: String,
    val variant: Variant,
    val gpuVendor: GpuVendor,
    /** Android API level the package needs (its meta.json minApi). */
    val minApi: Int,
    val fileName: String,
    val downloadUrl: String,
    /** The release page, for credit and for the person to check the source. */
    val sourceUrl: String,
    val sizeBytes: Long,
    /** Pinned SHA-256 of the asset (GitHub's digest), lower-case hex. */
    val sha256: String,
  )

  // Pinned 2026-12-20 from the GitHub API; meta.json of each package read and matched.
  val entries: List<Entry> = listOf(
    Entry(
      id = "stevenmxz-unified-r4",
      title = "Turnip v27.0.0 R4 — Unified",
      provider = "StevenMXZ",
      description = "Turnip (Mesa) mais novo, um pacote só para Adreno 6xx, 7xx e 8xx. Vulkan 1.4.370.",
      variant = Variant.UNIFIED, gpuVendor = GpuVendor.ADRENO, minApi = 28,
      fileName = "Turnip_v27.0.0-R4-Unified.zip",
      downloadUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v27-r4/Turnip_v27.0.0-R4-Unified.zip",
      sourceUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/tag/v27-r4",
      sizeBytes = 2_621_110,
      sha256 = "ca48c45e297cd8d946d07eadb06758d861d710fd58747b379357849f7218fb4e",
    ),
    Entry(
      id = "stevenmxz-gen8-v41",
      title = "Turnip Gen8 V41",
      provider = "StevenMXZ",
      description = "Turnip (Mesa) feito para Adreno 8xx. Vulkan 1.4.370.",
      variant = Variant.GEN8, gpuVendor = GpuVendor.ADRENO, minApi = 28,
      fileName = "Turnip_Gen8_V41.zip",
      downloadUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v27-r4/Turnip_Gen8_V41.zip",
      sourceUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/tag/v27-r4",
      sizeBytes = 2_589_370,
      sha256 = "7de273e2f306beaa3134d64e922f15ddd0a4a841a062e81b1d8a4877b4ae6906",
    ),
    Entry(
      id = "stevenmxz-oneui-r4",
      title = "Turnip v27.0.0 R4 — OneUI",
      provider = "StevenMXZ",
      description = "Turnip (Mesa) com a correção para o problema dos Samsung com OneUI. Vulkan 1.4.370.",
      variant = Variant.ONEUI, gpuVendor = GpuVendor.ADRENO, minApi = 28,
      fileName = "Turnip_v27.0.0-R4-Oneui.zip",
      downloadUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v27-r4/Turnip_v27.0.0-R4-Oneui.zip",
      sourceUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/tag/v27-r4",
      sizeBytes = 2_588_479,
      sha256 = "d76551863ced6e311bbaa906ba1213a09573b3f33b608f09f9de97fed1c6de51",
    ),
    Entry(
      id = "stevenmxz-standard-r4",
      title = "Turnip v27.0.0 R4",
      provider = "StevenMXZ",
      description = "Turnip (Mesa) padrão para Adreno 6xx e 7xx. Vulkan 1.4.370.",
      variant = Variant.STANDARD, gpuVendor = GpuVendor.ADRENO, minApi = 28,
      fileName = "Turnip_v27.0.0-R4.zip",
      downloadUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v27-r4/Turnip_v27.0.0-R4.zip",
      sourceUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/tag/v27-r4",
      sizeBytes = 2_588_336,
      sha256 = "d4405b137f5938ee5de11f70a718bd81786d1607420e205d62ad35d63ea4aed6",
    ),
    Entry(
      id = "stevenmxz-gen8-v41-patched",
      title = "Turnip Gen8 V41 — patched",
      provider = "StevenMXZ",
      description = "Gen8 com correções experimentais para Adreno 8xx. Pode ajudar num jogo e atrapalhar em outro.",
      variant = Variant.GEN8_PATCHED, gpuVendor = GpuVendor.ADRENO, minApi = 28,
      fileName = "Turnip_Gen8_V41_patched.zip",
      downloadUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v27-r4/Turnip_Gen8_V41_patched.zip",
      sourceUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/tag/v27-r4",
      sizeBytes = 2_621_108,
      sha256 = "aa9a0bef9138a30a81b0036ee661e8878e463e14cf5aa8db72bc066ea35e55e2",
    ),
    Entry(
      id = "stevenmxz-r4-patch-a7xx",
      title = "Turnip v27.0.0 R4 — patch A7xx",
      provider = "StevenMXZ",
      description = "Correções experimentais para Adreno 7xx de primeira geração (ex.: 725). Testado principalmente nela.",
      variant = Variant.A7XX_PATCHED, gpuVendor = GpuVendor.ADRENO, minApi = 28,
      fileName = "Turnip_v27.0.0-R4-patch.zip",
      downloadUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v27.0.0-R4-patch/Turnip_v27.0.0-R4-patch.zip",
      sourceUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/tag/v27.0.0-R4-patch",
      sizeBytes = 2_589_838,
      sha256 = "59e779c26558590b649e29322015ec073714589eecc4be0424b285d814011c32",
    ),
    Entry(
      id = "k11mch1-r8",
      title = "Turnip v26.0.0 R8",
      provider = "K11MCH1",
      description = "Turnip (Mesa) da coleção clássica do K11MCH1, para Adreno 6xx e 7xx. Vulkan 1.4.335.",
      variant = Variant.K11_STANDARD, gpuVendor = GpuVendor.ADRENO, minApi = 27,
      fileName = "Turnip_v26.0.0_R8.zip",
      downloadUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/download/v26.0.0-rc08/Turnip_v26.0.0_R8.zip",
      sourceUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/tag/v26.0.0-rc08",
      sizeBytes = 3_478_359,
      sha256 = "e634db0f929e2205e95511c769071817d0390180ec72c8e690bc76375e813715",
    ),
    Entry(
      id = "k11mch1-r8-gmem",
      title = "Turnip v26.0.0 R8 — Gmem",
      provider = "K11MCH1",
      description = "Variante Gmem do K11MCH1, indicada para Adreno 710 e 720.",
      variant = Variant.K11_GMEM, gpuVendor = GpuVendor.ADRENO, minApi = 27,
      fileName = "Turnip_v26.0.0_R8_Gmem.zip",
      downloadUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/download/v26.0.0-rc08/Turnip_v26.0.0_R8_Gmem.zip",
      sourceUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/tag/v26.0.0-rc08",
      sizeBytes = 3_478_156,
      sha256 = "b60bffe2844a271cd293011de307fe06d28549bd5b93d03749b7c9f39af4114b",
    ),
    Entry(
      id = "k11mch1-r8-sysmem",
      title = "Turnip v26.0.0 R8 — Sysmem",
      provider = "K11MCH1",
      description = "Variante Sysmem do K11MCH1, para Adreno 6xx e 7xx.",
      variant = Variant.K11_SYSMEM, gpuVendor = GpuVendor.ADRENO, minApi = 27,
      fileName = "Turnip_v26.0.0_R8_Sysmem.zip",
      downloadUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/download/v26.0.0-rc08/Turnip_v26.0.0_R8_Sysmem.zip",
      sourceUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/tag/v26.0.0-rc08",
      sizeBytes = 3_478_168,
      sha256 = "a440085d55c3108325133bb07538696791d78a184d1c3f1adac0fa85167ea3d6",
    ),
    Entry(
      id = "k11mch1-a8xx-beta",
      title = "Turnip a8xx (beta)",
      provider = "K11MCH1",
      description = "Suporte a Adreno 8xx do K11MCH1, declarado muito beta pelo próprio autor.",
      variant = Variant.K11_A8XX, gpuVendor = GpuVendor.ADRENO, minApi = 27,
      fileName = "turnip_a8xx.zip",
      downloadUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/download/v26.0.0-rc08/turnip_a8xx.zip",
      sourceUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/tag/v26.0.0-rc08",
      sizeBytes = 2_477_437,
      sha256 = "27e400a39cae06ac22695d74b837449868f712c679662c5793776bd575eca3bd",
    ),
    Entry(
      id = "malisx2-0.7.2",
      title = "malisx2 0.7.2",
      provider = "malisx2 (bmdhacks)",
      description = "Driver Vulkan aberto para Mali (G31–G720 da lista do autor), feito para emuladores, inclusive o hakuX.",
      variant = Variant.MALISX2, gpuVendor = GpuVendor.MALI, minApi = 29,
      fileName = "malisx2-0.7.2-1a8e3cbe73.zip",
      downloadUrl = "https://github.com/bmdhacks/malisx2/releases/download/v0.7.2/malisx2-0.7.2-1a8e3cbe73.zip",
      sourceUrl = "https://github.com/bmdhacks/malisx2/releases/tag/v0.7.2",
      sizeBytes = 4_222_856,
      sha256 = "640c148c25a77b4cf70e66f7a69cb4c731623b392b5307a035eae74482e62467",
    ),
    Entry(
      id = "malisx2-0.7.1",
      title = "malisx2 0.7.1",
      provider = "malisx2 (bmdhacks)",
      description = "Versão anterior do malisx2, para voltar atrás se a 0.7.2 der problema neste celular.",
      variant = Variant.MALISX2_PREVIOUS, gpuVendor = GpuVendor.MALI, minApi = 29,
      fileName = "malisx2-0.7.1-11f03ca291.zip",
      downloadUrl = "https://github.com/bmdhacks/malisx2/releases/download/v0.7.1/malisx2-0.7.1-11f03ca291.zip",
      sourceUrl = "https://github.com/bmdhacks/malisx2/releases/tag/v0.7.1",
      sizeBytes = 4_219_467,
      sha256 = "0bbaebb4cad149abd194b0d285d9f9c5f938294a08121544124bda1ef172162f",
    ),
    Entry(
      id = "panvk-r11",
      title = "PanVK Mali r11 (Mesa 27.0.0-devel)",
      provider = "JimVulkan",
      description = "PanVK da Mesa para Mali Bifrost, Valhall e 5ª geração (até Immortalis-G925). Android 12 ou mais novo.",
      variant = Variant.PANVK, gpuVendor = GpuVendor.MALI, minApi = 31,
      fileName = "mali-panvk-27.0.0-devel-r11.zip",
      downloadUrl = "https://github.com/JimVulkan/mali-panvk/releases/download/v1.7.0/mali-panvk-27.0.0-devel-r11.zip",
      sourceUrl = "https://github.com/JimVulkan/mali-panvk/releases/tag/v1.7.0",
      sizeBytes = 4_652_438,
      sha256 = "fb2ddaa2456988e458fc39ece5ede507729c22f138477f481e185d38596b8dc3",
    ),
    Entry(
      id = "panvk-r10",
      title = "PanVK Mali r10 (Mesa 27.0.0-devel)",
      provider = "JimVulkan",
      description = "Versão anterior do PanVK do JimVulkan, para voltar atrás se a r11 der problema neste celular.",
      variant = Variant.PANVK_PREVIOUS, gpuVendor = GpuVendor.MALI, minApi = 31,
      fileName = "mali-panvk-27.0.0-devel-r10.zip",
      downloadUrl = "https://github.com/JimVulkan/mali-panvk/releases/download/v1.6.0/mali-panvk-27.0.0-devel-r10.zip",
      sourceUrl = "https://github.com/JimVulkan/mali-panvk/releases/tag/v1.6.0",
      sizeBytes = 4_600_283,
      sha256 = "7e97db4d79d81ec9461d1e0676b62a865561cb56e21c151693aa25ffbe749f1c",
    ),
  )

  /** Mali models malisx2 0.7.2 lists as supported (its release notes, 2026-12-17). */
  private val MALISX2_MODELS = setOf(
    "G31", "G51", "G52", "G76", "G57", "G68", "G77", "G78", "G78AE",
    "G310", "G510", "G610", "G710", "G615", "G715", "G620", "G720",
  )

  /** Mali models JimVulkan's PanVK r11 lists as supported (its release notes, 2026-12-16). */
  private val PANVK_MODELS = setOf(
    "G31", "G51", "G52", "G71", "G72", "G76", "G57", "G68", "G77", "G78",
    "G610", "G710", "G615", "G715", "G720", "Immortalis-G925", "G1-Ultra",
  )

  /** The badge and reason of [entry] on this phone. */
  fun verdict(specs: Specs, entry: Entry): Verdict {
    if (!specs.supportsCustomDriver || specs.gpuVendor == GpuVendor.XCLIPSE ||
      specs.gpuVendor == GpuVendor.POWERVR
    ) {
      return Verdict(Badge.INCOMPATIBLE, Reason.INCOMPATIBLE_NO_CUSTOM_DRIVER)
    }
    if (specs.gpuVendor != GpuVendor.UNKNOWN && specs.gpuVendor != entry.gpuVendor) {
      return Verdict(Badge.INCOMPATIBLE, Reason.INCOMPATIBLE_WRONG_GPU)
    }
    if (entry.minApi > specs.sdkInt) {
      return Verdict(Badge.INCOMPATIBLE, Reason.INCOMPATIBLE_MIN_API, entry.minApi)
    }
    return when (entry.gpuVendor) {
      GpuVendor.ADRENO -> adrenoVerdict(specs, entry)
      GpuVendor.MALI -> maliVerdict(specs, entry)
      else -> Verdict(Badge.INCOMPATIBLE, Reason.INCOMPATIBLE_WRONG_GPU)
    }
  }

  private fun adrenoVerdict(specs: Specs, entry: Entry): Verdict {
    val gen = specs.adrenoGeneration
      ?: return Verdict(Badge.EXPERIMENTAL, Reason.EXPERIMENTAL_UNKNOWN_MODEL)
    val model = specs.adrenoModel ?: 0
    fun wrongGen() = Verdict(Badge.INCOMPATIBLE, Reason.INCOMPATIBLE_WRONG_GENERATION)
    return when (entry.variant) {
      Variant.UNIFIED -> when {
        gen !in 6..8 -> wrongGen()
        specs.isSamsung -> Verdict(Badge.COMPATIBLE, Reason.COMPATIBLE_NOT_ONEUI)
        gen == 8 -> Verdict(Badge.COMPATIBLE, Reason.COMPATIBLE_ALTERNATIVE) // Gen8 is the 8xx build
        else -> Verdict(Badge.RECOMMENDED, Reason.RECOMMENDED_MAIN)
      }
      Variant.GEN8 -> when {
        gen != 8 -> wrongGen()
        specs.isSamsung -> Verdict(Badge.COMPATIBLE, Reason.COMPATIBLE_NOT_ONEUI)
        else -> Verdict(Badge.RECOMMENDED, Reason.RECOMMENDED_GEN8)
      }
      Variant.ONEUI -> when {
        gen !in 6..8 -> wrongGen()
        specs.isSamsung -> Verdict(Badge.RECOMMENDED, Reason.RECOMMENDED_ONEUI)
        else -> Verdict(Badge.COMPATIBLE, Reason.COMPATIBLE_ALTERNATIVE)
      }
      Variant.STANDARD, Variant.K11_STANDARD, Variant.K11_SYSMEM ->
        if (gen in 6..7) Verdict(Badge.COMPATIBLE, Reason.COMPATIBLE_ALTERNATIVE) else wrongGen()
      Variant.K11_GMEM -> when {
        model == 710 || model == 720 -> Verdict(Badge.COMPATIBLE, Reason.COMPATIBLE_GMEM)
        gen in 6..7 -> Verdict(Badge.COMPATIBLE, Reason.COMPATIBLE_ALTERNATIVE)
        else -> wrongGen()
      }
      Variant.GEN8_PATCHED ->
        if (gen == 8) Verdict(Badge.EXPERIMENTAL, Reason.EXPERIMENTAL_PATCHED) else wrongGen()
      Variant.A7XX_PATCHED ->
        if (gen == 7) Verdict(Badge.EXPERIMENTAL, Reason.EXPERIMENTAL_PATCHED) else wrongGen()
      Variant.K11_A8XX ->
        if (gen == 8) Verdict(Badge.EXPERIMENTAL, Reason.EXPERIMENTAL_A8XX_BETA) else wrongGen()
      else -> Verdict(Badge.INCOMPATIBLE, Reason.INCOMPATIBLE_WRONG_GPU)
    }
  }

  private fun maliVerdict(specs: Specs, entry: Entry): Verdict {
    val model = specs.maliModel
      ?: return Verdict(Badge.EXPERIMENTAL, Reason.EXPERIMENTAL_UNKNOWN_MODEL)
    val inMalisx2 = model in MALISX2_MODELS
    val inPanvk = model in PANVK_MODELS
    fun notListed() = Verdict(Badge.INCOMPATIBLE, Reason.INCOMPATIBLE_MODEL_NOT_LISTED)
    return when (entry.variant) {
      Variant.MALISX2 ->
        if (inMalisx2) Verdict(Badge.RECOMMENDED, Reason.RECOMMENDED_MAIN) else notListed()
      Variant.MALISX2_PREVIOUS ->
        if (inMalisx2) Verdict(Badge.COMPATIBLE, Reason.COMPATIBLE_ALTERNATIVE) else notListed()
      Variant.PANVK -> when {
        !inPanvk -> notListed()
        // malisx2 does not cover this model (Immortalis-G925, G71…): PanVK is the only
        // catalogue driver for it, experimental nature stated in the reason.
        !inMalisx2 -> Verdict(Badge.RECOMMENDED, Reason.RECOMMENDED_ONLY_COVER)
        else -> Verdict(Badge.EXPERIMENTAL, Reason.EXPERIMENTAL_NEWER_MESA)
      }
      Variant.PANVK_PREVIOUS ->
        if (inPanvk) Verdict(Badge.COMPATIBLE, Reason.COMPATIBLE_ALTERNATIVE) else notListed()
      else -> Verdict(Badge.INCOMPATIBLE, Reason.INCOMPATIBLE_WRONG_GPU)
    }
  }

  /** The catalogue sorted for the screen: recommended first, incompatible last. */
  fun sortedFor(specs: Specs): List<Pair<Entry, Verdict>> =
    entries.map { it to verdict(specs, it) }
      .sortedWith(compareBy({ it.second.badge.ordinal }, { entries.indexOf(it.first) }))

  /** The entry to highlight as this phone's recommendation, or null: system driver only. */
  fun recommended(specs: Specs): Entry? =
    sortedFor(specs).firstOrNull { it.second.badge == Badge.RECOMMENDED }?.first
      ?: sortedFor(specs).firstOrNull { it.second.usable }?.first

  /** Why a download did not end stored. */
  enum class DownloadError { NETWORK, CHECKSUM, NOT_A_DRIVER, API }

  data class DownloadResult(val error: DownloadError? = null)

  /**
   * [entry] downloaded from its pinned GitHub release asset, checked against the pinned
   * size and SHA-256, validated as a driver package and kept in the store beside the
   * others (GpuDriverHelper.storeDriverPackage) — not put in use: selecting is the
   * person's tap. [onProgress] gets bytes so far and the total, as they arrive.
   */
  suspend fun download(
    context: Context,
    entry: Entry,
    onProgress: (downloaded: Long, total: Long) -> Unit,
  ): DownloadResult = withContext(Dispatchers.IO) {
    val tmp = File(context.cacheDir, "driver_download_${entry.id}.zip")
    try {
      val digest = MessageDigest.getInstance("SHA-256")
      var downloaded = 0L
      val conn = (URL(entry.downloadUrl).openConnection() as HttpURLConnection).apply {
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "RespawnX")
      }
      try {
        if (conn.responseCode !in 200..299) {
          Log.e(TAG, "Download of ${entry.id} answered ${conn.responseCode}")
          return@withContext DownloadResult(DownloadError.NETWORK)
        }
        conn.inputStream.use { input ->
          tmp.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
              currentCoroutineContext().ensureActive()
              val read = input.read(buffer)
              if (read < 0) break
              output.write(buffer, 0, read)
              digest.update(buffer, 0, read)
              downloaded += read
              onProgress(downloaded, entry.sizeBytes)
            }
          }
        }
      } finally {
        conn.disconnect()
      }
      val sha = digest.digest().joinToString("") { "%02x".format(it) }
      if (downloaded != entry.sizeBytes || sha != entry.sha256) {
        Log.e(TAG, "Download of ${entry.id} does not match the pinned asset ($downloaded bytes, $sha)")
        return@withContext DownloadResult(DownloadError.CHECKSUM)
      }
      val stored = GpuDriverHelper.storeDriverPackage(context, tmp, entry.fileName)
      when (stored.error) {
        null -> DownloadResult()
        GpuDriverHelper.AddError.API -> DownloadResult(DownloadError.API)
        else -> DownloadResult(DownloadError.NOT_A_DRIVER)
      }
    } catch (e: IOException) {
      Log.e(TAG, "Download of ${entry.id} failed", e)
      DownloadResult(DownloadError.NETWORK)
    } finally {
      tmp.delete()
    }
  }
}
