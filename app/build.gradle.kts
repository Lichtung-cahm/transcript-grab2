plugins {
    id("com.android.application")
}

// GitHub Actions 每次构建都有递增的编号，用它当版本号，新包可以直接覆盖安装旧包
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "app.transcriptgrab"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.transcriptgrab"
        minSdk = 26
        // 34 而不是 35：避免 Android 15 强制全面屏后界面被状态栏遮住
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"

        // 只打 64 位 ARM，几乎所有近几年的安卓手机都是这个架构，安装包能小一半以上
        ndk {
            abiFilters.add("arm64-v8a")
        }
    }

    // 固定签名：每次云端构建出来的包签名一致，才能覆盖安装
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // youtubedl-android 需要把 python 等原生库解压到磁盘上运行
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // 内置 Python + yt-dlp，见 https://github.com/yausername/youtubedl-android
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    // 统一 Kotlin 标准库版本，避免依赖里新旧 stdlib 冲突
    implementation(platform("org.jetbrains.kotlin:kotlin-bom:2.0.21"))
}
