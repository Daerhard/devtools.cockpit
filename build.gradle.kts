
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.kover)
    alias(libs.plugins.gradle.versions.plugin)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.kotlin.serialization)
}

group = "io.daerhard.devtools"
version = "0.1.0"

repositories {
    mavenCentral()
}

dependencies {
    annotationProcessor(libs.spring.boot.configuration.processor)

    developmentOnly(libs.spring.boot.devtools)

    // Spring Boot
    implementation(libs.spring.boot.starter.web)
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.websocket)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.jackson)

    // Kotlin
    implementation(libs.jackson.module.kotlin)
    implementation(libs.kotlinx.serialization)
    implementation(libs.kotlinx.coroutines.core)

    // PTY
    implementation(libs.pty4j)

    // Utils
    implementation(libs.oshai.logging)
    runtimeOnly(libs.logstash)

    // Test
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.mockk)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    val envFile = rootProject.file(".env")
    if (envFile.exists()) {
        envFile.readLines()
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
            .forEach { line ->
                val cleaned = line.removePrefix("export ").trim()
                val eqIndex = cleaned.indexOf('=')
                if (eqIndex > 0) {
                    val key = cleaned.substring(0, eqIndex).trim()
                    val value = cleaned.substring(eqIndex + 1).trim()
                    environment(key, value)
                }
            }
    }
}

tasks.getByName<Jar>("jar") {
    enabled = false
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

tasks.withType<KotlinCompile> {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.addAll(listOf("-Xjsr305=strict"))
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}
