import org.jetbrains.compose.desktop.application.dsl.TargetFormat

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
    mainClass.set("com.sketchify.desktop.spike.StylusSpikeAppKt")
    jvmArgs("--enable-native-access=ALL-UNNAMED")

    val jvmCompilation = kotlin.jvm().compilations.getByName("main")
    classpath(
        jvmCompilation.output.allOutputs,
        jvmCompilation.runtimeDependencyFiles,
    )
}

compose.desktop {
    application {
        mainClass = "com.sketchify.desktop.SketchifyDesktopAppKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED")

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Sketchify"
            packageVersion = "0.1.0"
            description = "Sketchify — Personal Math, Code & Handwriting Notes"
            vendor = "Sketchify"
            // Bundle all JDK modules so SQLite JDBC, Ktor TLS, and Java 25 FFM never miss a runtime module.
            includeAllModules = true

            windows {
                iconFile.set(project.file("src/jvmMain/resources/icons/sketchify.ico"))
                menu = true
                menuGroup = "Sketchify"
                shortcut = true
                perUserInstall = true
                dirChooser = true
                upgradeUuid = "8f4c1b7e-6d3a-4b2e-9a1c-5e7f3d2c1b0a"
            }
        }
    }
}
