plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvm()

    sourceSets {
        jvmMain.dependencies {
            implementation(project(":shared"))
            implementation(libs.compose.ui)
            implementation(libs.compose.foundation)
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.sketchfy.desktop.MainKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED")
    }
}
