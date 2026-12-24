import org.gradle.kotlin.dsl.support.serviceOf
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
  id("org.jetbrains.kotlin.jvm") // version comes with the Android plugin
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.compose.multiplatform)
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
java {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
  implementation(compose.desktop.currentOs)
  implementation(libs.compose.desktop.material3)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.swing)
  testImplementation(libs.junit)
}

compose.desktop {
  application {
    mainClass = "com.storiq.desktop.MainKt"
    nativeDistributions {
      targetFormats(TargetFormat.Deb, TargetFormat.Msi)
      packageName = "StorIQ"
      packageVersion = "1.0.3"
      description = "Find duplicate and unwanted files"
      linux {
        packageName = "storiq"
        iconFile = file("icons/storiq.png")
        shortcut = true
        menuGroup = "Utility"
      }
      windows {
        iconFile = file("icons/storiq.ico")
        shortcut = true
        menuGroup = "StorIQ"
        // Lets a newer installer replace an older one. Never change it.
        upgradeUuid = "6f0c1f0e-3f5b-4c0f-9b52-5a1d0c7e84b1"
      }
    }
  }
}

// A runnable jar for 64-bit Windows that any computer can build (the .msi has to be built on Windows).
// Compose's own jar task keeps only the graphics library of the computer it runs on.
tasks.register<Jar>("windowsJar") {
  archiveFileName = "StorIQ-windows.jar"
  destinationDirectory = layout.buildDirectory.dir("windows")
  duplicatesStrategy = DuplicatesStrategy.EXCLUDE
  manifest { attributes("Main-Class" to "com.storiq.desktop.MainKt") }
  from(sourceSets.main.get().output)
  val libraries = configurations.runtimeClasspath
  dependsOn(libraries)
  val archives = serviceOf<ArchiveOperations>()
  from(libraries.map { files -> files.map { archives.zipTree(it) } })
  exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "**/module-info.class")
  exclude("*.so", "*.so.sha256", "*.dylib", "*.dylib.sha256", "*-arm64.dll", "*-arm64.dll.sha256")
}
