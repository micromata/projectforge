import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("buildlogic.pf-module-conventions")
    id("org.jetbrains.kotlin.jvm")
}

tasks.withType<KotlinCompile> {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

// The host of external apps (dev-docs/external-apps.md): a binary of its own per app, started, supervised and passed
// through by ProjectForge.
dependencies {
    api(project(":projectforge-business"))
    api(project(":projectforge-rest"))
    testImplementation(libs.org.springframework.spring.test)
    testImplementation(testFixtures(project(":projectforge-business")))
}

// The app of the tests (src/test/resources/META-INF/projectforge/app.properties) in the Spring context of
// ExternalAppHostTest: not run (no binary), its role READER given to the test group.
tasks.withType<Test>().configureEach {
    systemProperty("projectforge.app.testapp.mode", "off")
    systemProperty("projectforge.app.testapp.roles.READER", "testGroup")
}

description = "projectforge-external-apps"
