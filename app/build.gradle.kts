import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.kotlin.ksp)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.englesoft.netspeedindicator"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.englesoft.netspeedindicator"
        minSdk = 28
        targetSdk = 37
        versionCode = 6
        versionName = "3.0.3"

        // BUG-005: libnetspeed.so is only built for arm64-v8a.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        create("release") {
            val storeFilePath = System.getenv("RELEASE_STORE_FILE")
            val signingEnv = mapOf(
                "RELEASE_STORE_FILE" to storeFilePath,
                "RELEASE_STORE_PASSWORD" to System.getenv("RELEASE_STORE_PASSWORD"),
                "RELEASE_KEY_ALIAS" to System.getenv("RELEASE_KEY_ALIAS"),
                "RELEASE_KEY_PASSWORD" to System.getenv("RELEASE_KEY_PASSWORD"),
            )
            val present = signingEnv.values.count { !it.isNullOrBlank() }
            if (present in 1 until signingEnv.size) {
                val missing = signingEnv.filterValues { it.isNullOrBlank() }.keys
                throw org.gradle.api.GradleException(
                    "Incomplete release signing configuration; missing env var(s): " +
                        missing.joinToString(", ")
                )
            }
            if (!storeFilePath.isNullOrBlank()) {
                val keystore = file(storeFilePath)
                if (!keystore.isFile || keystore.length() == 0L) {
                    throw org.gradle.api.GradleException(
                        "RELEASE_STORE_FILE does not point to a non-empty keystore: $storeFilePath"
                    )
                }
                storeFile = keystore
                storePassword = signingEnv.getValue("RELEASE_STORE_PASSWORD")
                keyAlias = signingEnv.getValue("RELEASE_KEY_ALIAS")
                keyPassword = signingEnv.getValue("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    // Material Icons Core only (IMP-005); extended-only glyphs are
    // vendored locally (see VendoredIcons.kt).
    implementation(libs.androidx.compose.material.icons.core)
    
    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    
    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    
    // Navigation
    implementation(libs.navigation.compose)
    
    // Serialization
    implementation(libs.kotlinx.serialization.json)
    
    // Lifecycle (IMP-021: lifecycle-viewmodel-compose had no direct
    // call site and was removed; runtime-compose provides
    // collectAsStateWithLifecycle.)
    implementation(libs.androidx.lifecycle.runtime.compose)
    
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    // IMP-006: androidTestImplementation deps + runner removed; the
    // project has no androidTest source set. Re-add with a real
    // instrumented test.
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
// BUG-002: a release bundle must never silently degrade to unsigned.
gradle.taskGraph.whenReady {
    val buildsRelease = allTasks.any {
        it.name == "assembleRelease" || it.name == "bundleRelease" ||
            it.name == "packageRelease" || it.name == "packageReleaseBundle"
    }
    // T03-BUG-007: Android Studio / `-P` builds inject signing as project
    // properties, a legitimate AGP signing source; do not reject them.
    val injectedSigning = listOf(
        "android.injected.signing.store.file", "android.injected.signing.store.password",
        "android.injected.signing.key.alias", "android.injected.signing.key.password"
    ).all { project.hasProperty(it) }
    if (buildsRelease && !injectedSigning) {
        val missing = listOf(
            "RELEASE_STORE_FILE", "RELEASE_STORE_PASSWORD",
            "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD"
        ).filter { System.getenv(it).isNullOrBlank() }
        if (missing.isNotEmpty()) {
            throw org.gradle.api.GradleException(
                "assembleRelease requires signing env var(s): " + missing.joinToString(", ")
            )
        }
    }
}

// BUG-005: fail packaging fast when libnetspeed.so is absent (fresh
// clone) instead of shipping an APK that crashes on loadLibrary.
val nativeLibFile = layout.projectDirectory
    .file("src/main/jniLibs/arm64-v8a/libnetspeed.so").asFile

val verifyNativeLib by tasks.registering {
    description = "Verify libnetspeed.so exists in jniLibs/arm64-v8a"
    doLast {
        val so = nativeLibFile
        if (!so.isFile || so.length() == 0L) {
            throw org.gradle.api.GradleException(
                "Missing native library: ${so.path}\n" +
                    "Build it first (see BUILDING.md): " +
                    "cargo ndk -t arm64-v8a -o app/src/main/jniLibs " +
                    "--manifest-path rust/netspeedindicator-bridge/Cargo.toml build --release"
            )
        }
    }
}

tasks.configureEach {
    if (name == "packageDebug" || name == "packageRelease" ||
        name == "packageDebugBundle" || name == "packageReleaseBundle"
    ) {
        dependsOn(verifyNativeLib)
    }
}
