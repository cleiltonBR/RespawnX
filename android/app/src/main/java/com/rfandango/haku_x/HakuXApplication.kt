package com.rfandango.haku_x

import android.app.Application
import android.content.Context
import com.rfandango.haku_x.data.Logs
import java.io.File

class HakuXApplication : Application() {

  override fun onCreate() {
    super.onCreate()
    val sp = getSharedPreferences("x1box_prefs", Context.MODE_PRIVATE)
    /* Fixed sticks are the default (owner, 2026-12-20): floating centre is
     * opt-in only. One-time reset so installs that inherited the old
     * floating default come up fixed; re-enable in Settings if wanted. */
    if (!sp.getBoolean("touch_stick_fixed_default_v1", false)) {
      sp.edit().putBoolean(TouchStickOptions.PREF_FLOATING_CENTER, false)
        .putBoolean("touch_stick_fixed_default_v1", true).apply()
    }
    TouchStickOptions.floatingCenter = sp.getBoolean(TouchStickOptions.PREF_FLOATING_CENTER, false)
    TouchStickOptions.deadZone = sp.getFloat(TouchStickOptions.PREF_DEAD_ZONE, TouchStickOptions.DEFAULT_DEAD_ZONE)
    TouchStickOptions.responseExponent = sp.getFloat(TouchStickOptions.PREF_RESPONSE_EXPONENT, TouchStickOptions.DEFAULT_RESPONSE_EXPONENT)
    TouchStickOptions.sensitivityLeft = sp.getFloat(TouchStickOptions.PREF_SENSITIVITY_LEFT, 1f)
    TouchStickOptions.sensitivityRight = sp.getFloat(TouchStickOptions.PREF_SENSITIVITY_RIGHT, 1f)
    TouchStickOptions.smoothingMs = sp.getFloat(TouchStickOptions.PREF_SMOOTHING_MS, TouchStickOptions.DEFAULT_SMOOTHING_MS)
    /* The main process's start is an app session's (data/Logs.kt); a game
     * process (":native") starts its own log in NativeCoreActivity. */
    if (getProcessName() == packageName) {
      Logs.startApp(this)
      dropPerfMaps()
      dropRemovedNeural()
    }
  }

  /* The neural-rendering experiment (removed 2026-12-20 at the owner's
   * request) kept imported model copies and the QNN context cache under
   * filesDir/neural — hundreds of MB in the app's private data. Delete
   * that folder and the experiment's orphaned preference keys once; the
   * user's originals outside the app, saves and other settings are not
   * touched. Cheap no-op once gone. */
  private fun dropRemovedNeural() = Thread {
    File(filesDir, "neural").deleteRecursively()
    for (name in listOf("x1box_prefs", "per_game_settings")) {
      val sp = getSharedPreferences(name, Context.MODE_PRIVATE)
      val orphaned = sp.all.keys.filter { it.contains("neural") || it.contains("relight") }
      if (orphaned.isNotEmpty()) {
        val editor = sp.edit()
        orphaned.forEach { editor.remove(it) }
        editor.apply()
      }
    }
  }.start()

  /* Earlier cores wrote a JIT symbol map (perf-<pid>.map, tens of MB) into
   * the files folder at every launch and never removed it: 3.3 GB on one
   * device. Gone at the app's start, but for a process still running. */
  private fun dropPerfMaps() = Thread {
    filesDir.listFiles { _, name -> name.startsWith("perf-") && name.endsWith(".map") }?.forEach { f ->
      val pid = f.name.removePrefix("perf-").removeSuffix(".map")
      if (!File("/proc/$pid").exists()) f.delete()
    }
  }.start()
}
