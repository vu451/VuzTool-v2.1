import com.android.build.api.artifact.SingleArtifact
import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

abstract class StripStoreSensitivePermissionsTask : DefaultTask() {
  @get:InputFile
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val mergedManifest: RegularFileProperty

  @get:OutputFile
  abstract val updatedManifest: RegularFileProperty

  @TaskAction
  fun run() {
    var xml = mergedManifest.get().asFile.readText(Charsets.UTF_8)
    val strippedPermissions = listOf(
      "android.permission.REQUEST_INSTALL_PACKAGES",
      "android.permission.SYSTEM_ALERT_WINDOW",
      "com.termux.permission.RUN_COMMAND",
    )
    for (perm in strippedPermissions) {
      val regex = Regex("""\s*<uses-permission[^>]*android:name="${Regex.escape(perm)}"[^>]*/>\s*""")
      xml = regex.replace(xml, "\n")
    }
    updatedManifest.get().asFile.writeText(xml, Charsets.UTF_8)
  }
}

val resolvedDistChannel = (project.findProperty("distributionChannel") as? String ?: "direct")
  .trim().lowercase().let { if (it == "store") "store" else "direct" }

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.vuztool.kxmpzq"
    minSdk = 26
    targetSdk = 36
    val vuzBaseCode = (project.findProperty("VUZ_VERSION_CODE") as? String)?.toIntOrNull() ?: 5
    val ciBuildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
    versionCode = (ciBuildNumber?.coerceAtLeast(vuzBaseCode)) ?: vuzBaseCode
    versionName = (project.findProperty("VUZ_VERSION_NAME") as? String ?: "3.0.0").trim()

    buildConfigField("String", "DISTRIBUTION_CHANNEL", "\"$resolvedDistChannel\"")

    val supportEmail = ((project.findProperty("SUPPORT_EMAIL") as? String)
      ?: System.getenv("SUPPORT_EMAIL")
      ?: "support@vuztool.example").trim().replace("\"", "")
    buildConfigField("String", "SUPPORT_EMAIL", "\"$supportEmail\"")

    val certPins = ((project.findProperty("BACKEND_CERT_PINS") as? String)
      ?: System.getenv("BACKEND_CERT_PINS")
      ?: "").trim().replace("\"", "")
    buildConfigField("String", "BACKEND_CERT_PINS", "\"$certPins\"")

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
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
      isDebuggable = false
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        val cachedSdk36Dir = file("/home/appuser/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7")
        if (cachedSdk36Dir.exists()) {
          it.systemProperty("robolectric.dependency.dir", cachedSdk36Dir.absolutePath)
          it.systemProperty("robolectric.offline", "true")
        }
      }
    }
  }
  val disableAbiSplits = (project.findProperty("disableAbiSplits") as? String)?.toBooleanStrictOrNull()
    ?: gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
  splits {
    abi {
      isEnable = !disableAbiSplits
      reset()
      include("armeabi-v7a", "arm64-v8a", "x86_64")
      isUniversalApk = !disableAbiSplits
    }
  }
  packaging {
    resources {
      excludes += listOf(
        "META-INF/LICENSE*",
        "META-INF/NOTICE*",
        "DebugProbesKt.bin",
      )
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
  lint {
    abortOnError = false
    checkReleaseBuilds = false
    disable += setOf("MissingTranslation", "ExtraTranslation")
  }
}

if (resolvedDistChannel == "store") {
  androidComponents {
    onVariants { variant ->
      val taskName = "strip${variant.name.replaceFirstChar { it.uppercase() }}StorePermissions"
      val stripTask = tasks.register<StripStoreSensitivePermissionsTask>(taskName)
      variant.artifacts.use(stripTask)
        .wiredWithFiles(
          StripStoreSensitivePermissionsTask::mergedManifest,
          StripStoreSensitivePermissionsTask::updatedManifest,
        )
        .toTransform(SingleArtifact.MERGED_MANIFEST)
    }
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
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
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  implementation(libs.firebase.ai)
  implementation(libs.firebase.firestore)
  implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  releaseImplementation(libs.firebase.appcheck.playintegrity)
  releaseImplementation(libs.firebase.appcheck.recaptcha)
  debugImplementation(libs.firebase.appcheck.debug)
  implementation(libs.tink.android)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.play.services)
  // implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  implementation(libs.retrofit)
  implementation(libs.zxing.core)
  implementation(libs.shizuku.api)
  implementation(libs.shizuku.provider)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.biometric)
  implementation(libs.bcprov.jdk18on)
  implementation(libs.androidx.glance.appwidget)
  implementation(libs.androidx.glance.material3)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.okhttp.mockwebserver)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
