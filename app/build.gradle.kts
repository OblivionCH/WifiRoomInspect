plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // Kotlin 2.0 起 Compose 编译器作为独立插件引入，不再使用 composeOptions
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.fieldops.wifiinspect"
    compileSdk = 35
    // 显式指定，避免 AGP 去自动下载其它版本的 build-tools
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.fieldops.wifiinspect"
        minSdk = 26          // Android 8.0+，覆盖绝大多数在用设备
        targetSdk = 35
        versionCode = 17
        versionName = "1.6.1"
    }

    buildTypes {
        release {
            // 自己用，不混淆，方便以后看崩溃堆栈
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 用 debug 签名打包 release，方便直接安装到手机（不对外发布）
            signingConfig = signingConfigs.getByName("debug")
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
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // LocalLifecycleOwner + LifecycleEventObserver：从系统设置返回时自动刷新 WiFi 状态
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
