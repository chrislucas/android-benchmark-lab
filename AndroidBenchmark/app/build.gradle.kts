plugins {
  alias(libs.plugins.android.application)
  // AGP 9 já traz o Kotlin embutido: não aplique org.jetbrains.kotlin.android.
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)     // chaves @Serializable do Navigation 3
  alias(libs.plugins.androidx.baselineprofile) // consome o perfil gerado em :benchmark:macro
}

android {
  namespace = "com.br.androidbenchmark"
  compileSdk { version = release(37) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.br.androidbenchmark"
    minSdk = 26
    targetSdk = 37
    versionCode = 1
    versionName = "1.0"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    // Experimento de startup escolhido NA HORA DO BUILD (passo 12):
    //   ./gradlew ... -PjankyStartup=true
    // Um campo `var` na Application (como no PDF) nunca pode ser trocado antes do onCreate().
    buildConfigField(
      "boolean",
      "JANKY_STARTUP",
      providers.gradleProperty("jankyStartup").getOrElse("false"),
    )
  }

  buildTypes {
    release {
      // R8: minificação + otimização. Medir performance SEM R8 é medir outro app.
      optimization { enable = true }
      // Só para o laboratório: assina com a chave de debug para instalar o release/benchmark localmente.
      signingConfig = signingConfigs.getByName("debug")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }
}

kotlin { jvmToolchain(17) }

dependencies {
  // Features e núcleo
  implementation(project(":core:common"))
  implementation(project(":core:designsystem"))
  implementation(project(":core:engine"))
  implementation(project(":core:database"))
  implementation(project(":feature:home"))
  implementation(project(":feature:dashboard"))
  implementation(project(":feature:animation"))
  implementation(project(":feature:portfolio"))
  implementation(project(":feature:telemetry"))

  // Android / Compose
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(platform(libs.androidx.compose.bom))

  // Navigation 3
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
  implementation(libs.kotlinx.serialization.json)

  // Background
  implementation(libs.androidx.work.runtime)

  // Performance
  implementation(libs.androidx.tracing)                 // trace("Seção") { } → aparece no Perfetto
  implementation(libs.androidx.compose.runtime.tracing) // nomes dos @Composable no Perfetto (composition tracing)
  implementation(libs.androidx.profileinstaller)        // instala o Baseline Profile fora da Play Store
  "baselineProfile"(project(":benchmark:macro"))        // de onde vem o baseline-prof.txt

  // Vazamentos: SÓ em debug. Nunca em release/benchmark (ele próprio pesa e pausa o app para heap dumps).
  debugImplementation(libs.leakcanary.android)
  androidTestImplementation(libs.leakcanary.android.instrumentation)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.core)
}
