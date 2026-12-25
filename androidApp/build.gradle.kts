import java.util.Properties

// Guarded stub for Plan 5 (Android companion app, minSdk = 26).
// AGP activation is deferred until ANDROID_HOME or local.properties sdk.dir is configured.
val hasAndroidSdk = !System.getenv("ANDROID_HOME").isNullOrBlank() ||
    !System.getenv("ANDROID_SDK_ROOT").isNullOrBlank() ||
    rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
        Properties().apply { file.inputStream().use(::load) }.getProperty("sdk.dir")
    }.isNullOrBlank().not()

if (!hasAndroidSdk) {
    logger.info("Skipping :androidApp Android configuration (no Android SDK configured).")
}
