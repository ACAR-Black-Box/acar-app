// Developer tools that run on the JVM, outside the app.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":recording-format"))
    implementation(libs.tink)
}

// ./gradlew verifySegments -Psegments=<folder from adb>  (see docs/verifier-un-enregistrement.md)
val verifySegments by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Opens the Segments pulled from a debug build with the development key, checks them and joins them."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "io.github.acar_black_box.tools.VerifySegmentsKt"
    val segments = providers.gradleProperty("segments")
    val invocationDirectory = gradle.startParameter.currentDir
    val privateKey = layout.projectDirectory.file("dev-key/development-private-key.hex").asFile
    argumentProviders.add(
        CommandLineArgumentProvider {
            val folder = segments.orNull
                ?: throw GradleException("Give the folder pulled from the phone: -Psegments=<folder>")
            listOf(invocationDirectory.resolve(folder).absolutePath, privateKey.absolutePath)
        },
    )
}
