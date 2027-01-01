import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

// Release signing: read from keystore.properties (git-ignored) or environment variables.
val keystoreProps = Properties().apply {
  val f = rootProject.file("keystore.properties")
  if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? =
  keystoreProps.getProperty(key) ?: System.getenv(env)

android {
  namespace = "com.storiq.app"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.storiq.app"
    minSdk = 26
    targetSdk = 36
    versionCode = 2
    versionName = "1.1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    create("release") {
      val keystorePath = signingValue("storeFile", "KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = rootProject.file(keystorePath)
      storePassword = signingValue("storePassword", "STORE_PASSWORD")
      keyAlias = signingValue("keyAlias", "KEY_ALIAS") ?: "upload"
      keyPassword = signingValue("keyPassword", "KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    // One APK to share directly (outside Play): the release build with only the phone CPU types,
    // arm64-v8a and armeabi-v7a, which cover practically every phone in use (about 69 MB instead of 150 MB).
    // Play gets the app bundle from bundleRelease, with every CPU type; Play sends each phone only its own.
    create("share") {
      initWith(getByName("release"))
      matchingFallbacks += listOf("release")
      ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    debug {
      applicationIdSuffix = ".debug"
      versionNameSuffix = "-debug"
      signingConfig = signingConfigs.getByName("debugConfig")
      // -PdebugAbi=arm64-v8a: a slimmer debug APK with one CPU type, for phones short on space.
      (project.findProperty("debugAbi") as String?)?.let { ndk { abiFilters += it } }
    }
  }
  // -Psideload: a debug APK to install on other phones from a file (see src/sideload/AndroidManifest.xml).
  // The share build always leaves the same part out (src/share/AndroidManifest.xml).
  if (project.hasProperty("sideload")) sourceSets.getByName("debug").manifest.srcFile("src/sideload/AndroidManifest.xml")
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  androidResources {
    generateLocaleConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      // Robolectric can't load its native library from a temp folder whose path has a space
      // (Windows user names like "Work PC"), so tests use one inside the build folder.
      all { t ->
        val tmp = layout.buildDirectory.dir("tmp/unit-tests").get().asFile
        t.doFirst { tmp.mkdirs() }
        t.systemProperty("java.io.tmpdir", tmp.absolutePath)
        // Its Android jars must also sit in a folder without a space: on such a PC, put them in
        // ../robolectric-jars (next to the project) and tests use them from there.
        val jars = rootProject.file("../robolectric-jars")
        if (System.getProperty("user.home").contains(' ') && jars.isDirectory) t.systemProperty("robolectric.dependency.dir", jars.absolutePath)
      }
    }
  }
  bundle {
    abi { enableSplit = true }
    density { enableSplit = true }
    // All languages stay in every install: lyrics translation and transliteration need them.
    language { enableSplit = false }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

// Secrets Gradle Plugin: reads .env, falls back to .env.example.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.biometric)
  implementation(libs.androidx.heifwriter)
  implementation(libs.zxing.core)
  implementation(libs.media3.transformer)
  implementation(libs.media3.effect)
  implementation(libs.media3.common)
  implementation(libs.media3.exoplayer)
  implementation(libs.media3.ui)
  implementation(libs.media3.session)
  // Cast to a TV or speaker (Google Cast).
  implementation(libs.media3.cast)
  implementation(libs.androidx.work.runtime)
  // On-device ML (models delivered by Google Play services, not bundled): WhatsApp junk buckets.
  implementation(libs.mlkit.text)
  implementation(libs.mlkit.labeling)
  implementation(libs.mlkit.faces)
  implementation(libs.mlkit.barcode)
  implementation(libs.mlkit.translate)
  implementation(libs.mlkit.langid)
  // Camera document scanner (edges, straightening, PDF), delivered by Google Play services.
  implementation(libs.mlkit.docscan)
  // Optional smarter photo recognition (CLIP), model downloaded on request
  implementation(libs.onnxruntime.android)
  implementation(libs.play.services.auth)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  implementation(libs.coil.video)
  implementation(libs.firebase.ai)
  implementation(libs.firebase.appcheck.recaptcha)
  implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  // Front camera for the sing-along video.
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.video)
  implementation(libs.androidx.camera.view)
  implementation(libs.kotlinx.coroutines.core)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  // Real org.json for JVM tests (Android's copy is only a stub there)
  testImplementation("org.json:json:20240303")
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
}
