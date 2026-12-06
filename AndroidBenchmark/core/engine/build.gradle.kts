// Kotlin/JVM puro, sem plugin Android: compila rápido, testa na JVM em milissegundos e
// pode ser consumido por módulos Android (o Microbenchmark roda este código no ART do aparelho).
plugins {
  alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(17) }

dependencies {
  testImplementation(libs.junit)
}
