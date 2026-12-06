plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.compose.compiler)
}

android {
  namespace = "com.br.androidbenchmark.feature.telemetry"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig {
    minSdk = 26
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures { compose = true }
  testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin { jvmToolchain(17) }

dependencies {
  implementation(project(":core:designsystem"))
  implementation(libs.androidx.work.runtime)
  implementation(libs.androidx.tracing) // traceAsync nas chamadas de "rede"
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  api(libs.kotlinx.collections.immutable) // ImmutableList aparece na API pública das telas

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.turbine)
}
