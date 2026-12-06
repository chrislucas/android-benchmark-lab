plugins {
  // Módulo de TESTE: instrumenta o APK do :app "de fora", em outro processo.
  alias(libs.plugins.android.test)
  // Cria as variantes benchmarkRelease / nonMinifiedRelease no app e aqui, e a tarefa generateBaselineProfile.
  alias(libs.plugins.androidx.baselineprofile)
}

android {
  namespace = "com.br.androidbenchmark.benchmark.macro"
  compileSdk { version = release(37) { minorApiLevel = 1 } }

  defaultConfig {
    minSdk = 28 // Macrobenchmark: API 23+; traces completos e perfis só a partir de 28/29.
    targetSdk = 37
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
  }

  targetProjectPath = ":app"

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { jvmToolchain(17) }

baselineProfile {
  // Usa o aparelho/emulador conectado (alternativa: Gradle Managed Devices no CI).
  useConnectedDevices = true
}

dependencies {
  implementation(libs.androidx.test.ext.junit)
  implementation(libs.androidx.test.uiautomator)
  implementation(libs.androidx.benchmark.macro.junit4)
}
