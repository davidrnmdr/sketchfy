plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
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
            implementation(libs.compose.material3)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.cio)
            implementation(libs.sqldelight.sqlite.driver)
            runtimeOnly(libs.kotlinx.coroutines.swing)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
        }
    }
}

tasks.withType<Test> {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

tasks.register<JavaExec>("runStylusSpike") {
    group = "application"
    description = "Runs the Milestone 0 dark-paper Win32 stylus spike window."
    mainClass.set("com.sketchfy.desktop.spike.StylusSpikeAppKt")
    jvmArgs("--enable-native-access=ALL-UNNAMED")

    val jvmCompilation = kotlin.jvm().compilations.getByName("main")
    classpath(
        jvmCompilation.output.allOutputs,
        jvmCompilation.runtimeDependencyFiles,
    )
}

compose.desktop {
    application {
        mainClass = "com.sketchfy.desktop.SketchfyDesktopAppKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED")
    }
}
