plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.wbbridge.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.wbbridge.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 22
        versionName = "0.15.1"
    }

    // 开发签名固定为仓库里的 dev-keystore.p12。
    // CI 的 runner 每次都是新的，默认 debug 签名每次都会变，装不上覆盖包。
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("dev-keystore.p12")
            storePassword = "wb-bridge-dev-2026"
            keyAlias = "wb-dev"
            keyPassword = "wb-bridge-dev-2026"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
