import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.plugins.kotlinMultiplatform.toGav())
    implementation(libs.plugins.kotlinJvm.toGav())
    implementation(libs.plugins.kotlinSerialization.toGav())

    implementation(libs.plugins.composeMultiplatform.toGav())
    implementation(libs.plugins.composeCompiler.toGav())

    implementation(libs.plugins.ktor.toGav())
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

fun org.gradle.plugin.use.PluginDependency.toGav(): String =
    "${pluginId}:${pluginId}.gradle.plugin:${version}"

fun org.gradle.api.provider.Provider<org.gradle.plugin.use.PluginDependency>.toGav(): String =
    get().toGav()
