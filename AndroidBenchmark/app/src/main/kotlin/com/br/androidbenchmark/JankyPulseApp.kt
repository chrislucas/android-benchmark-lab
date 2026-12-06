package com.br.androidbenchmark

import android.app.Application
import android.os.StrictMode
import androidx.tracing.trace
import com.br.androidbenchmark.di.AppContainer

class JankyPulseApp : Application() {

  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    // StrictMode em debug: acusa disco/rede na main thread no Logcat (tag StrictMode).
    if (BuildConfig.DEBUG) enableStrictMode()

    trace("JankyPulseApp.onCreate") {
      container = AppContainer(this)
      // Passo 12: aqui entra o experimento de startup (BuildConfig.JANKY_STARTUP).
    }
  }

  private fun enableStrictMode() {
    StrictMode.setThreadPolicy(
      StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build(),
    )
    StrictMode.setVmPolicy(
      StrictMode.VmPolicy.Builder().detectActivityLeaks().detectLeakedClosableObjects().penaltyLog().build(),
    )
  }
}
