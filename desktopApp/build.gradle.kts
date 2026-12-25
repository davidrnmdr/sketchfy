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
            runtimeOnly(libs.kotlinx.coroutines.swing)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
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
        mainClass = "com.sketchfy.desktop.MainKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED")
    }
}
