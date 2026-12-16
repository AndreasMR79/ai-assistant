import org.gradle.api.tasks.testing.Test

plugins {
    id("org.jetbrains.kotlin.jvm")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
