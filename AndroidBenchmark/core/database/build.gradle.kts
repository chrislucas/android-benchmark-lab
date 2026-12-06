plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.ksp)   // o compilador do Room roda como processador KSP
  alias(libs.plugins.room)  // exporta o schema (versionado no Git) e configura o KSP
}

android {
  namespace = "com.br.androidbenchmark.core.database"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig {
    minSdk = 26
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { jvmToolchain(17) }

room {
  // Schema exportado = histórico das migrações revisável em PR. exportSchema = false (do PDF) joga isso fora.
  schemaDirectory("$projectDir/schemas")
}

dependencies {
  api(libs.androidx.room.runtime)
  ksp(libs.androidx.room.compiler)

  androidTestImplementation(libs.junit)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.ext.junit)
}
