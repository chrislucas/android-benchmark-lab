plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.compose.compiler)
}

android {
  namespace = "com.br.androidbenchmark.feature.dashboard"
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

// Relatório de estabilidade do compilador do Compose, só quando pedido (custa tempo de build):
//   ./gradlew :feature:dashboard:assembleRelease -PcomposeReports
composeCompiler {
  if (providers.gradleProperty("composeReports").isPresent) {
    reportsDestination = layout.buildDirectory.dir("compose_compiler")
    metricsDestination = layout.buildDirectory.dir("compose_compiler")
  }
}

dependencies {
  implementation(project(":core:designsystem"))
  implementation(project(":core:engine"))           // MovingVolatility
  implementation(libs.androidx.activity.compose)    // ReportDrawnWhen (TTFD)
  implementation(libs.androidx.tracing)             // trace("Dashboard:...") nas linhas da lista
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  api(libs.kotlinx.collections.immutable) // ImmutableList aparece na API pública das telas

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.turbine)
}
