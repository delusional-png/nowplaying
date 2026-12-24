plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val discordSdkDir = layout.buildDirectory.dir("discord_sdk_native")

val extractDiscordSdk by tasks.registering(Copy::class) {
    from(zipTree(file("libs/discord_partner_sdk.aar"))) {
        include("prefab/modules/discord_partner_sdk/include/**")
        include("jni/arm64-v8a/libdiscord_partner_sdk.so")
    }
    into(discordSdkDir)
}

tasks.named("preBuild") {
    dependsOn(extractDiscordSdk)
}

android {
    namespace = "com.delusional.nowplaying"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.delusional.nowplaying"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-fexceptions", "-frtti")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DDISCORD_SDK_DIR=${discordSdkDir.get().asFile.absolutePath}"
                )
            }
        }
    }

    flavorDimensions += "edition"
    productFlavors {
        create("full") {
            dimension = "edition"
            buildConfigField("boolean", "HAS_MEDIA_LISTENER", "true")
            buildConfigField("String", "EDITION_NAME", "\"full\"")
        }
        create("playSafe") {
            dimension = "edition"
            buildConfigField("boolean", "HAS_MEDIA_LISTENER", "false")
            buildConfigField("String", "EDITION_NAME", "\"play-safe\"")
        }
    }

    signingConfigs {
        create("persistent") {
            val ks = file("nowplaying.jks")
            if (ks.exists()) {
                storeFile = ks
                storePassword = System.getenv("KEYSTORE_PASSWORD") ?: "nowplaying123"
                keyAlias = System.getenv("KEY_ALIAS") ?: "nowplaying"
                keyPassword = System.getenv("KEY_PASSWORD") ?: "nowplaying123"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (file("nowplaying.jks").exists()) {
                signingConfig = signingConfigs.getByName("persistent")
            }
        }
        debug {
            isMinifyEnabled = false
            if (file("nowplaying.jks").exists()) {
                signingConfig = signingConfigs.getByName("persistent")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        jniLibs {
            pickFirsts += listOf("**/libc++_shared.so", "**/libdiscord_partner_sdk.so")
        }
    }
}

dependencies {
    implementation(files("libs/discord_partner_sdk.aar"))

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
