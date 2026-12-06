plugins {
  alias(libs.plugins.android.library)
  // Configura o runner, a variante de teste em release e as tarefas de relatório do Microbenchmark.
  alias(libs.plugins.androidx.benchmark)
}

android {
  namespace = "com.br.androidbenchmark.benchmark.micro"
  compileSdk { version = release(37) { minorApiLevel = 1 } }

  defaultConfig {
    minSdk = 26
    testInstrumentationRunner = "androidx.benchmark.junit4.AndroidBenchmarkRunner"
    // Emulador = números não confiáveis em valor absoluto. Liberamos só para ESTUDO (comparação relativa).
    // Nunca suprima DEBUGGABLE: medir um build debuggable mede o interpretador, não o seu código.
    testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR,LOW-BATTERY"
  }

  // O benchmark roda no APK de teste em release (sem debuggable), como o app do usuário.
  testBuildType = "release"
  buildTypes {
    release { isDefault = true }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { jvmToolchain(17) }

dependencies {
  androidTestImplementation(project(":core:engine"))
  androidTestImplementation(project(":core:database"))
  androidTestImplementation(libs.androidx.benchmark.junit4)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.junit)
}
