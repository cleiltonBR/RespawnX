import java.util.Base64
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
  id("org.jetbrains.kotlin.plugin.compose")
}

val keystorePropertiesFile = rootProject.file("key.properties")
val keystoreProperties = Properties()
val hasKeystoreProperties = keystorePropertiesFile.exists()

if (hasKeystoreProperties) {
  keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }
}

val hasReleaseKeystore = hasKeystoreProperties &&
  listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all {
    !keystoreProperties.getProperty(it).isNullOrBlank()
  }

val ciKeystoreFile = rootProject.file("hakuX-upload.jks")
val ciStorePassword = providers.gradleProperty("ciStorePassword").orNull
val ciKeyAlias = providers.gradleProperty("ciKeyAlias").orNull
val ciKeyPassword = providers.gradleProperty("ciKeyPassword").orNull
val hasCiKeystore = ciKeystoreFile.exists() &&
  !ciStorePassword.isNullOrBlank() &&
  !ciKeyAlias.isNullOrBlank() &&
  !ciKeyPassword.isNullOrBlank()
/* Definitive RespawnX identity (from 1.4.0): applicationId
 * com.cleiltonbr.respawnx (standard flavor, no suffix; debug keeps its
 * own .debug variant alongside), always signed with
 * the permanent CI keystore, and a versionCode that only ever increases
 * (never the CI run number, never lower than any shipped build: the old
 * fixed code was 1000000). Every future release MUST bump both
 * versionName and this code, so each new version installs over the
 * previous one preserving data. The workflow still passes
 * -PciVersionCode; it is intentionally ignored. */
val fixedVersionCode = 1000004

android {
  namespace = "com.rfandango.haku_x"
  compileSdk = 36
  buildToolsVersion = "36.1.0"
  ndkVersion = "29.0.14206865"

  defaultConfig {
    applicationId = "com.cleiltonbr.respawnx"
    minSdk = 28
    targetSdk = 36

    versionCode = fixedVersionCode
    versionName = "1.4.3"

    ndk {
      abiFilters += listOf("arm64-v8a")
    }
    // The native core (libhakuxcore.so, libSDL3.so) comes prebuilt in
    // src/main/jniLibs from native/ (tools/native/app-libs.sh); the app
    // builds no native code of its own.

  }

  // Separate package identity used only to test REDMAGIC Game Space recognition.
  // The normal HakuX debug/release application IDs remain unchanged.
  flavorDimensions += "distribution"
  productFlavors {
    create("standard") {
      dimension = "distribution"
      applicationId = "com.cleiltonbr.respawnx"
      resValue("string", "app_name", "RespawnX")
    }
    create("redmagic") {
      dimension = "distribution"
      applicationId = "com.kurogame.wutheringwaves.global"
      resValue("string", "app_name", "RespawnX REDMAGIC Test")
    }
  }

  signingConfigs {
    if (hasCiKeystore) {
      create("ci") {
        storeFile = ciKeystoreFile
        storePassword = ciStorePassword
        keyAlias = ciKeyAlias
        keyPassword = ciKeyPassword
      }
    }
    if (hasReleaseKeystore) {
      create("release") {
        storeFile = file(keystoreProperties.getProperty("storeFile"))
        storePassword = keystoreProperties.getProperty("storePassword")
        keyAlias = keystoreProperties.getProperty("keyAlias")
        keyPassword = keystoreProperties.getProperty("keyPassword")
      }
    }
  }

  buildTypes {
    debug {
      if (hasCiKeystore) {
        signingConfig = signingConfigs.getByName("ci")
      }
      applicationIdSuffix = ".debug"
      resValue("string", "app_name", "RespawnX Debug")
      ndk {
        debugSymbolLevel = "NONE"
      }
      // A debuggable app is never compiled ahead of time: its Kotlin runs in
      // ART's interpreter until the JIT picks it up. Unshrunk (28 MB of dex),
      // the interpreter's method and field caches kept missing, and the
      // library stuttered on fast scrolls. R8 shrinks and optimizes it as in
      // release; names are kept (proguard-debug.pro).
      isMinifyEnabled = true
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro",
        "proguard-debug.pro"
      )
    }
    create("redmagicTest") {
      initWith(getByName("debug"))
      applicationIdSuffix = ""
      resValue("string", "app_name", "RespawnX REDMAGIC Test")
      isDebuggable = true
      matchingFallbacks += listOf("debug", "release")
      isMinifyEnabled = true
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro",
        "proguard-debug.pro"
      )
      if (hasCiKeystore) {
        signingConfig = signingConfigs.getByName("ci")
      }
    }
    create("seriesXTest") {
      applicationIdSuffix = ".seriesx"
      resValue("string", "app_name", "RespawnX Series X Test")
      isDebuggable = true
      matchingFallbacks += listOf("debug", "release")
      isMinifyEnabled = true
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro",
        "proguard-debug.pro"
      )
      if (hasCiKeystore) {
        signingConfig = signingConfigs.getByName("ci")
      }
    }
    release {
      resValue("string", "app_name", "RespawnX")
      isMinifyEnabled = true
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro"
      )
      // Definitive builds use the permanent CI keystore (same key as every
      // shipped build) unless a local release keystore is configured.
      if (hasReleaseKeystore) {
        signingConfig = signingConfigs.getByName("release")
      } else if (hasCiKeystore) {
        signingConfig = signingConfigs.getByName("ci")
      }
    }
  }


  packaging {
    resources.excludes += setOf(
      "**/*.md",
      "META-INF/LICENSE*",
      "META-INF/NOTICE*"
    )
    jniLibs.useLegacyPackaging = true
    jniLibs.keepDebugSymbols += setOf("**/*.so")
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
  }

  buildFeatures {
    compose = true
    buildConfig = true    // BuildConfig.DEBUG: what only debug builds show (the hitch line)
  }

  // The repository's mods/ folder as assets/mods (syncModAssets below).
  sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/modAssets").get().asFile)
}

// The repository's mods/ folder (mods and cheats per game: mods/README.md),
// packed as the APK's assets/mods for the library's Mods & cheats; its
// README stays out.
val syncModAssets = tasks.register<Sync>("syncModAssets") {
  from(rootProject.file("../mods")) { exclude("README.md") }
  into(layout.buildDirectory.dir("generated/modAssets/mods"))
}
tasks.named("preBuild") { dependsOn(syncModAssets) }

// RespawnX identity art (launcher icons, home banner image/video) is kept as
// base64 text in respawn-assets/ and decoded into res/ before the build, so
// the art travels with the source. File names encode the res path with "__".
val decodeRespawnAssets = tasks.register("decodeRespawnAssets") {
  val srcDir = layout.projectDirectory.dir("respawn-assets").asFile
  val resDir = layout.projectDirectory.dir("src/main/res").asFile
  inputs.dir(srcDir)
  doLast {
    val groups = srcDir.listFiles { f -> f.name.contains(".b64") }
      ?.groupBy { it.name.substringBefore(".b64") } ?: emptyMap()
    groups.forEach { (base, parts) ->
      val rel = base.replace("__", "/")
      val out = File(resDir, rel)
      out.parentFile.mkdirs()
      val text = parts.sortedBy { it.name }.joinToString("") { it.readText() }
      out.writeBytes(Base64.getMimeDecoder().decode(text))
    }
  }
}
tasks.named("preBuild") { dependsOn(decodeRespawnAssets) }

dependencies {
  implementation("androidx.core:core-ktx:1.15.0")
  implementation("androidx.documentfile:documentfile:1.0.1")
  // Read common game archive formats downloaded from the store.
  implementation("com.github.junrar:junrar:7.5.10")
  implementation("org.apache.commons:commons-compress:1.28.0")
  implementation("org.tukaani:xz:1.10")
  implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-39")

  // The UI: Jetpack Compose with Material 3.
  implementation(platform("androidx.compose:compose-bom:2025.06.00"))
  implementation("androidx.compose.ui:ui")
  implementation("androidx.compose.ui:ui-tooling-preview")
  implementation("androidx.compose.material3:material3")
  implementation("androidx.compose.material:material-icons-core")
  // Extended icon set (SportsEsports, Folder, History) for the redesign's navigation.
  implementation("androidx.compose.material:material-icons-extended")
  implementation("androidx.activity:activity-compose:1.10.1")
  implementation("androidx.navigation:navigation-compose:2.9.0")
  implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
  implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
  implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
  implementation("io.coil-kt:coil-compose:2.7.0")
  debugImplementation("androidx.compose.ui:ui-tooling")

  // JVM unit tests (the hard disk image formats: data/hdd)
  testImplementation("junit:junit:4.13.2")
  testImplementation("org.json:json:20240303")
}

kotlin {
  compilerOptions {
    jvmTarget.set(JvmTarget.JVM_21)
  }
}
