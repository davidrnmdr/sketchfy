import com.android.build.api.dsl.ApplicationExtension
import java.util.Properties

val localProps: Properties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}

val hasAndroidSdk = !System.getenv("ANDROID_HOME").isNullOrBlank() ||
    !System.getenv("ANDROID_SDK_ROOT").isNullOrBlank() ||
    !localProps.getProperty("sdk.dir").isNullOrBlank()

fun computeOAuthScheme(clientId: String): String {
    val trimmed = clientId.trim()
    val suffix = ".apps.googleusercontent.com"
    if (trimmed.endsWith(suffix, ignoreCase = true)) {
        val prefix = trimmed.dropLast(suffix.length)
        if (prefix.isNotEmpty() && prefix.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }) {
            return "com.googleusercontent.apps.$prefix"
        }
    }
    return "com.sketchify.android"
}

fun escapeBuildConfigString(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

if (!hasAndroidSdk) {
    logger.info("Skipping :androidApp Android configuration (no Android SDK configured).")
} else {
    apply(plugin = "com.android.application")
    apply(plugin = "org.jetbrains.kotlin.plugin.compose")

    val configuredClientId = (findProperty("sketchifyAndroidClientId") as? String)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: localProps.getProperty("sketchify.androidClientId")?.trim().orEmpty()
    val oauthScheme = computeOAuthScheme(configuredClientId)

    extensions.configure<ApplicationExtension>("android") {
        namespace = "com.sketchify.android"
        compileSdk {
            version = release(37) {
                minorApiLevel = 1
            }
        }

        defaultConfig {
            applicationId = "com.sketchify.android"
            minSdk = 26
            targetSdk = 34
            versionCode = 1
            versionName = "0.1.0-snapshot"

            manifestPlaceholders["sketchifyOAuthScheme"] = oauthScheme
            buildConfigField(
                "String",
                "DEFAULT_ANDROID_OAUTH_CLIENT_ID",
                "\"${escapeBuildConfigString(configuredClientId)}\"",
            )
            buildConfigField(
                "String",
                "CONFIGURED_OAUTH_SCHEME",
                "\"${escapeBuildConfigString(oauthScheme)}\"",
            )
        }

        buildTypes {
            getByName("release") {
                isMinifyEnabled = false
            }
        }

        buildFeatures {
            compose = true
            buildConfig = true
        }

        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }

        packaging {
            resources {
                excludes += "/META-INF/{AL2.0,LGPL2.1}"
            }
        }

        testOptions {
            unitTests.all { test ->
                test.jvmArgs("--enable-native-access=ALL-UNNAMED")
            }
        }
    }

    dependencies {
        add("implementation", project(":shared"))
        add("implementation", libs.compose.ui)
        add("implementation", libs.compose.foundation)
        add("implementation", libs.compose.material3)
        add("implementation", libs.kotlinx.coroutines.core)
        add("implementation", libs.kotlinx.coroutines.android)
        add("implementation", libs.kotlinx.serialization.json)
        add("implementation", libs.ktor.client.core)
        add("implementation", libs.ktor.client.okhttp)
        add("implementation", libs.androidx.activity.compose)
        add("implementation", libs.androidx.core.ktx)
        add("implementation", libs.androidx.browser)
        add("implementation", libs.androidx.security.crypto)
        add("testImplementation", libs.junit4)
        add("testImplementation", kotlin("test"))
        add("testImplementation", libs.ktor.client.mock)
        add("testImplementation", libs.sqldelight.sqlite.driver)
    }
}
