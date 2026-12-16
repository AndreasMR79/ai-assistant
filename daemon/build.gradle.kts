plugins {
    id("dagrofa-ai.kotlin-jvm")
    application
    alias(libs.plugins.sqldelight)
    alias(libs.plugins.kotlinSerialization)
}

group = "dk.mustache.dagrofa.core"
version = "1.0.0"

application {
    mainClass.set("dk.mustache.dagrofa.core.daemon.MainKt")
    applicationName = "dagrofa-ai"
}

sqldelight {
    databases {
        create("OutboxDatabase") {
            packageName.set("dk.mustache.dagrofa.core.daemon.db")
        }
    }
}

tasks.named<CreateStartScripts>("startScripts") {
    doLast {
        val script = unixScript
        val anchor = "if [ -n \"\$JAVA_HOME\" ] ; then"
        val pin = "if [ -x /usr/libexec/java_home ] && DAGROFA_JDK=\$( /usr/libexec/java_home -v 17+ 2>/dev/null ) ; then\n" +
            "    JAVA_HOME=\$DAGROFA_JDK\n" +
            "fi\n"
        val text = script.readText()
        check(text.contains(anchor)) { "start script layout changed; JDK pin anchor not found" }
        script.writeText(text.replaceFirst(anchor, pin + anchor))
    }
}

tasks.withType<Test>().configureEach {
    environment("DAGROFA_AI_SERVER", "http://127.0.0.1:9")
}

dependencies {
    implementation(projects.shared)

    implementation(libs.pty4j)
    implementation(libs.clikt)

    implementation(libs.ktor.clientCore)
    implementation(libs.ktor.clientCio)

    implementation(libs.sqldelight.runtime)
    implementation(libs.sqldelight.sqliteDriver)

    implementation(libs.kotlinx.coroutinesCore)
    implementation(libs.kotlinx.serializationJson)
    implementation(libs.kotlinx.datetime)
    implementation(libs.logback)

    testImplementation(libs.kotlin.testJunit5)
}
