import com.android.build.api.variant.FilterConfiguration
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version: change appVersionName in gradle.properties, or pass -PappVersionName=x.y.z.
val appVersionName = providers.gradleProperty("appVersionName").get()
val versionMatch = requireNotNull(Regex("""(\d{1,3})\.(\d{1,2})\.(\d{1,2})""").matchEntire(appVersionName)) {
    "appVersionName must look like 1.2.3, got '$appVersionName'"
}
val (major, minor, patch) = versionMatch.destructured
val baseVersionCode = major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()

// Signing: environment variables (CI) or keystore.properties (local, not committed).
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun signingValue(env: String, key: String): String? =
    providers.environmentVariable(env).orNull?.takeIf { it.isNotBlank() } ?: keystoreProps.getProperty(key)

val storePath = signingValue("KEYSTORE_FILE", "storeFile")

android {
    namespace = "com.example.xraylite"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.xraylite"
        minSdk = 26
        targetSdk = 35
        versionCode = baseVersionCode
        versionName = appVersionName
        // The app is English only; drop library translations.
        resourceConfigurations += "en"
    }

    signingConfigs {
        if (storePath != null) {
            create("release") {
                storeFile = rootProject.file(storePath)
                storePassword = signingValue("KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signingValue("KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("KEY_PASSWORD", "keyPassword")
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
            // Debug key only when no release keystore is configured.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            // -Pxraylite.abi=... or gradle.properties narrows the build to one architecture.
            val abi = providers.gradleProperty("xraylite.abi").orNull
            include(*(abi?.let { arrayOf(it) } ?: arrayOf("arm64-v8a", "armeabi-v7a")))
            isUniversalApk = false
        }
    }

    packaging {
        jniLibs {
            // Compressed for a much smaller APK, at the cost of an extracted copy on the device.
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin-tooling-metadata.json",
                // Metadata only read by Kotlin reflection and tooling, which the app does not use.
                "kotlin/**", "META-INF/*.version", "META-INF/*.kotlin_module")
        }
    }

    // The geo databases in libv2ray.aar are unused: routing here has no geoip/geosite rules.
    androidResources {
        ignoreAssetsPattern = "!geoip.dat:!geosite.dat:!geoip-only-cn-private.dat"
    }

    dependenciesInfo {
        includeInApk = false
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

base {
    archivesName.set("XrayLite-$appVersionName")
}

// Each split APK needs its own versionCode; the 64-bit one ranks higher.
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters.find { it.filterType == FilterConfiguration.FilterType.ABI }?.identifier
            val offset = if (abi == "arm64-v8a") 2 else 1
            output.versionCode.set(baseVersionCode * 10 + offset)
        }
    }
}

dependencies {
    implementation(files("libs/libv2ray.aar"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
}
