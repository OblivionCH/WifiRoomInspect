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
        versionCode = 26
        versionName = "1.8.3"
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

    // 纯 JVM 单元测试：周算法、教学周、班序这些纯逻辑不该只能靠真机试
    testImplementation("junit:junit:4.13.2")
}

/**
 * 单元测试在**中文路径**下的绕行（本工程放在 `F://网络巡查//`）。
 *
 * 现象：`gradle test` 报 `ClassNotFoundException: ...WeekUtilTest` —— 类明明编译出来了
 * （`build/tmp/kotlin-classes/debugUnitTest` 里就是），测试进程就是看不见；
 * 把测试类单独复制到纯英文目录后，测试能跑起来，但接着报 `NoClassDefFoundError: WeekUtil`。
 * 也就是说 Gradle 传给 Test worker 的 classpath 上，**凡是带中文的条目全部失效**。
 * （同一个 JDK 手动 `java -cp "F://网络巡查//..."` 是正常的，问题出在传递方式上；
 *  AGP 那边也是靠 `android.overridePathCheck=true` 硬开的。）
 *
 * 处理：执行前把 classpath 里属于本工程的条目全部复制到纯 ASCII 的临时目录，
 * 用副本替换原条目。工程搬到纯英文路径后，这段只是多复制几 MB，不影响结果。
 */
tasks.withType<Test>().configureEach {
    val stageRoot = File(System.getProperty("java.io.tmpdir") ?: "C:/", "wifiinspect-unit-test")
    doFirst {
        stageRoot.deleteRecursively()
        stageRoot.mkdirs()
        val projectPrefix = rootProject.projectDir.absolutePath
        val staged = classpath.files.mapIndexedNotNull { index, file ->
            if (!file.exists()) return@mapIndexedNotNull null
            if (!file.absolutePath.startsWith(projectPrefix)) return@mapIndexedNotNull file
            val target = File(stageRoot, "cp$index")
            if (file.isDirectory) file.copyRecursively(target, overwrite = true) else file.copyTo(target, overwrite = true)
            target
        }
        classpath = files(staged)
    }
}
