// Format of the Recording folder and of a Segment file, and HPKE sealing: plain JVM code shared by
// the app and by the developer tools, so both read and write exactly the same bytes.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // Each consumer brings its own Tink flavour: tink-android in the app, tink on the JVM.
    compileOnly(libs.tink)
}
