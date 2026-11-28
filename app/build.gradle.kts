import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// -Pponte.abis=x86_64 builds one ABI for quick local checks.
val appAbis = providers.gradleProperty("ponte.abis").map { it.split(",") }.getOrElse(listOf("arm64-v8a", "x86_64", "armeabi-v7a"))
val appMinSdk = 26
val cmakeVersion = "3.22.1"
val nativeDepsDir = layout.buildDirectory.dir("native-deps")
val nativeJobs = providers.gradleProperty("ponte.nativeJobs").getOrElse("3")

// Release signing comes from keystore.properties (never committed); without it the release is unsigned.
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "io.github.mateusseiboth.ponte"
    // Compose 1.13 needs the 37.1 platform (Android 17 QPR); AGP downloads it when missing.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    ndkVersion = "27.1.12297006"

    defaultConfig {
        applicationId = "io.github.mateusseiboth.ponte"
        minSdk = appMinSdk
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
        ndk { abiFilters += appAbis }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DPONTE_DEPS_DIR=${nativeDepsDir.get().asFile.absolutePath}",
                    "-DPONTE_FREERDP_DIR=${rootDir.absolutePath}/external/freerdp",
                    "-DANDROID_STL=c++_static",
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = cmakeVersion
        }
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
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

    packaging {
        jniLibs.useLegacyPackaging = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
}

// FreeRDP and BoringSSL are built from the pinned submodules, one prefix per ABI, before CMake
// configures the app's native library. The script skips the work when nothing changed.
val sdkDir = androidComponents.sdkComponents.sdkDirectory
val ndkDir = androidComponents.sdkComponents.ndkDirectory
val depsScript = rootProject.file("scripts/build-native-deps.sh")
val systemPath = providers.environmentVariable("PATH").getOrElse("")
val nativeDeps = appAbis.map { abi ->
    tasks.register<Exec>("buildNativeDeps-$abi") {
        description = "Builds BoringSSL and FreeRDP for $abi"
        group = "build"
        val cmakeBin = sdkDir.map { it.dir("cmake/$cmakeVersion/bin").asFile.absolutePath }
        inputs.file(depsScript)
        outputs.upToDateWhen { false }
        commandLine("bash", depsScript.absolutePath, abi, nativeDepsDir.get().dir(abi).asFile.absolutePath, nativeJobs)
        environment("MIN_SDK", appMinSdk.toString())
        doFirst {
            environment("ANDROID_NDK_HOME", ndkDir.get().asFile.absolutePath)
            environment("CMAKE", "${cmakeBin.get()}/cmake")
            environment("PATH", "${cmakeBin.get()}:$systemPath")
        }
    }
}
tasks.configureEach {
    if (name.startsWith("configureCMake")) dependsOn(nativeDeps)
}
