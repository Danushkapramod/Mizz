import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val sdkDirPath: String? = localProps.getProperty("sdk.dir")
    ?: System.getenv("ANDROID_HOME")
    ?: System.getenv("ANDROID_SDK_ROOT")
val ndkVersionTarget = "27.2.12479018"
val cmakeVersionTarget = "3.22.1"

val hasSdkNdk = sdkDirPath != null &&
    file("$sdkDirPath/ndk/$ndkVersionTarget/source.properties").exists()
val explicitNdkDir: String? = localProps.getProperty("ndk.dir")
    ?: System.getenv("ANDROID_NDK_HOME")
    ?: System.getenv("ANDROID_NDK_ROOT")
val hasExplicitNdk = explicitNdkDir != null &&
    file("$explicitNdkDir/source.properties").exists()
val hasSdkCmake = sdkDirPath != null &&
    file("$sdkDirPath/cmake/$cmakeVersionTarget").exists()
val hasSystemCmake = file("/usr/bin/cmake").exists()

val isNdkReady = (hasSdkNdk || hasExplicitNdk) && (hasSdkCmake || hasSystemCmake)

android {
    namespace = "com.mizz.player.nativeengine"
    compileSdk = 35

    defaultConfig {
        minSdk = 29

        if (isNdkReady) {
            externalNativeBuild {
                cmake {
                    cppFlags += listOf("-std=c++20", "-O3", "-fvisibility=hidden", "-Wall", "-Wextra")
                    arguments += listOf("-DANDROID_STL=c++_shared")
                }
            }
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            }
        }
    }

    if (isNdkReady) {
        if (hasSdkNdk) {
            ndkVersion = ndkVersionTarget
        }
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                if (hasSdkCmake) {
                    version = cmakeVersionTarget
                }
            }
        }
    } else {
        logger.lifecycle("[Mizz :native-engine] Waiting for NDK $ndkVersionTarget & CMake $cmakeVersionTarget installation; CMake auto-enables once ready.")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit)
}
