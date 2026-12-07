plugins {
    id("java-library")
}

repositories {
    mavenLocal()
    gradlePluginPortal() // Spring Boot Plugins are here.
    maven { url = uri("https://oss.sonatype.org/content/repositories/public/") }
    maven { url = uri("https://repo.maven.apache.org/maven2/") }
    maven { url = uri("https://raw.githubusercontent.com/gephi/gephi/mvn-thirdparty-repo/") }
}

val libs = project.extensions.getByType<VersionCatalogsExtension>().named("libs")

// libs.versions etc. not available in buildSrc. Must use findVersion and findLibrary instead.

group = "org.projectforge"

extensions.configure<JavaPluginExtension> {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.isIncremental = true
}
/*
tasks.withType<KotlinCompile> {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}*/

// Mockito as java agent instead of self-attaching at runtime (dynamic agent loading will be disallowed by the JDK).
val mockitoAgent = configurations.create("mockitoAgent")

tasks.withType<Test>().configureEach {
    useJUnitPlatform() // JUnit Jupiter
    jvmArgs("-javaagent:${mockitoAgent.asPath}")
}

tasks.withType<Javadoc>() {
    options.encoding = "UTF-8"
}

configurations.all {
    resolutionStrategy {
        preferProjectModules() // Prioritize local modules.
        // ProjectForge uses Jackson 3 (tools.jackson). Jackson 2 is only pulled in by libraries (flyway, mpxj, mustang,
        // ez-vcard), each asking for another 2.x version: align them to one. The annotations (2.x) serve both.
        val jacksonVersion = libs.findVersion("com.fasterxml.jackson").get().requiredVersion
        val tools = libs.findVersion("tools.jackson").get().requiredVersion
        force("tools.jackson:jackson-bom:$tools")
        force("tools.jackson.core:jackson-core:$tools")
        force("tools.jackson.core:jackson-databind:$tools")
        force("com.fasterxml.jackson:jackson-bom:$jacksonVersion")
        force("com.fasterxml.jackson.core:jackson-core:$jacksonVersion")
        force("com.fasterxml.jackson.core:jackson-databind:$jacksonVersion")
        force("com.fasterxml.jackson.core:jackson-annotations:${libs.findVersion("com.fasterxml.jackson.annotations").get().requiredVersion}")
    }
}

dependencies {
    api(libs.findLibrary("org-jetbrains-kotlin-stdlib").get())
    api(libs.findLibrary("io-github-oshai-kotlin-logging").get())
    testImplementation(libs.findLibrary("org-junit-jupiter-api").get())
    testImplementation(libs.findLibrary("org-junit-jupiter-engine").get())
    testImplementation(libs.findLibrary("org-junit-platform-launcher").get())
    mockitoAgent(libs.findLibrary("org-mockito-core").get()) { isTransitive = false }
}
