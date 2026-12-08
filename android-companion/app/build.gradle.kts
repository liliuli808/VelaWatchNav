import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

val localPropsFile = rootProject.file("local.properties")
val localProps = Properties().apply {
    if (localPropsFile.exists()) {
        localPropsFile.inputStream().use { load(it) }
    }
}
val amapApiKey = localProps.getProperty("AMAP_API_KEY", "YOUR_AMAP_ANDROID_API_KEY")
// 可选：构建时写死 Watch 4 配对信息，免去在手机上手动输入。
// 只从 gitignore 的 local.properties（或 CI Secret）读取，源码中不出现明文。
val watchPairingKey = localProps.getProperty("WATCH_PAIRING_KEY", "").trim()
val watchMac = localProps.getProperty("WATCH_MAC", "").trim()

android {
    namespace = "com.jichi.velanav"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.jichi.velanav"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "1.0.3"

        manifestPlaceholders["AMAP_API_KEY"] = amapApiKey
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 可选调试：小米运动健康不返回节点时，用设备 did 作为节点 id
        buildConfigField("String", "WEAR_NODE_ID", "\"${localProps.getProperty("WEAR_NODE_ID", "")}\"")
        // 内置安装器默认配对信息（来自 local.properties / CI Secret）
        buildConfigField("String", "WATCH_PAIRING_KEY", "\"$watchPairingKey\"")
        buildConfigField("String", "WATCH_MAC", "\"$watchMac\"")
    }

    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("unified") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // 调试版同样使用同源 velanav.jks，确保 @system.interconnect 指纹一致
            signingConfigs.findByName("unified")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfigs.findByName("unified")?.let { signingConfig = it }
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

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    // 小米穿戴第三方互联 SDK（请将官方 AAR 放入 app/libs/xiaomi_wear_sdk.aar）
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))

    // 高德地图 Android 导航合包 SDK（含 3D 地图、定位、POI 搜索、步行/骑行/电动车导航）
    implementation("com.amap.api:navi-3dmap:10.0.700_3dmap10.0.700")
    // 9.7.x 的 search 与 navi-3dmap 合包重复打包了 com.amap.apis.utils.core 类，9.5.0 是最后一个不冲突的版本
    implementation("com.amap.api:search:9.5.0")

    // Jetpack Compose Material 3
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Coroutines & JSON
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Unit Tests
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
