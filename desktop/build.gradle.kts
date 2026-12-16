import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("dagrofa-ai.kotlin-jvm")
    id("dagrofa-ai.compose-multiplatform")
    alias(libs.plugins.composeHotReload)
}

dependencies {
    implementation(projects.shared)
    implementation(projects.daemon)
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)
    implementation(libs.logback)
}

compose.desktop {
    application {
        mainClass = "dk.mustache.dagrofa.core.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            modules("java.instrument", "java.management", "java.sql", "jdk.unsupported")
            packageName = "dk.mustache.dagrofa.core"
            packageVersion = "1.0.0"
        }
    }
}
