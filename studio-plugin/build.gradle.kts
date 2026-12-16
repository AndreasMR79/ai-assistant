import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.intellijPlatform)
}

// Machine-specific: the IDE this plugin compiles against. Override with
// -Pdagrofa.studio.path=... or a `dagrofa.studio.path` entry in local.properties.
version = "0.1.0"

val studioPath: String = providers.gradleProperty("dagrofa.studio.path")
    .orElse(providers.environmentVariable("DAGROFA_STUDIO_PATH"))
    .getOrElse("/Applications/Android Studio.app")

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        local(studioPath)
        bundledPlugin("org.jetbrains.plugins.terminal")
        bundledModule("intellij.terminal.frontend")
        testFramework(TestFrameworkType.Platform)
    }

    // Only the wire and cli types are used; :shared also carries Compose
    // Multiplatform, which has no place on an IDE classpath. Taking the jar
    // without its transitive graph keeps the plugin small and predictable.
    implementation(project(":shared")) { isTransitive = false }
    implementation(libs.kotlinx.serializationJson)
    implementation(libs.kotlinx.datetime)

    // The platform owns the coroutine dispatchers and service scopes, so the
    // plugin compiles against coroutines but uses the bundled copy at runtime.
    compileOnly(libs.kotlinx.coroutinesCore)

    testImplementation(libs.kotlin.testJunit5)
}

// The IDE supplies the Kotlin stdlib; shipping a second copy is what
// verifyPluginProjectConfiguration warns about. Compilation still sees it,
// only the packaged plugin drops it.
configurations.runtimeClasspath {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
}

intellijPlatform {
    pluginConfiguration {
        id = "dk.mustache.dagrofa.core.studio"
        name = "Cadence"
        version = project.version.toString()
        vendor {
            name = "Mustache"
        }
        ideaVersion {
            sinceBuild = "261"
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        ides {
            local(studioPath)
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
        // Studio Quail 4 bundles Kotlin 2.3.10; stay on that language level even
        // though the rest of the build compiles with a newer patch release.
        apiVersion = KotlinVersion.KOTLIN_2_3
        languageVersion = KotlinVersion.KOTLIN_2_3
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

tasks.test {
    useJUnitPlatform()
}
