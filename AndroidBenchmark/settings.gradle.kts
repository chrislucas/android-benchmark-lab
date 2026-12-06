pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("androidx.*")
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
      }
    }
    mavenCentral()
    gradlePluginPortal()
  }
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google {
      content {
        includeGroupByRegex("androidx.*")
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
      }
    }
    mavenCentral()
  }
}

plugins {
  id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "AndroidBenchmark"

// Aplicativo (alvo do Macrobenchmark e dos profilers)
include(":app")

// Núcleo compartilhado
include(":core:common")
include(":core:designsystem")
include(":core:engine")     // Kotlin/JVM puro: alvo do Microbenchmark de CPU/alocação
include(":core:database")   // Room: alvo do Microbenchmark de I/O

// Features (cada uma: data / domain / presentation)
include(":feature:home")
include(":feature:dashboard")
include(":feature:animation")
include(":feature:portfolio")
include(":feature:telemetry")

// Medição
include(":benchmark:micro")
include(":benchmark:macro")
