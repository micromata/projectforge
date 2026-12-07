import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.projectforge.BuildPropertiesGenerator
import org.springframework.boot.gradle.tasks.bundling.BootJar
import org.springframework.boot.gradle.tasks.run.BootRun
import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("org.springframework.boot") version libs.versions.org.springframework.boot.get()
    id("io.spring.dependency-management") version libs.versions.io.spring.dependency.management.get()
    java
    id("org.jetbrains.kotlin.jvm")
}

// Same targets as buildlogic.pf-module-conventions (not applied here). Without them compileJava would
// follow the running JDK (e.g. 21) and clash with the Kotlin target 17.
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

tasks.withType<KotlinCompile> {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

// Spring Boot's BOM (io.spring.dependency-management, applied above and only in this module) pins
// JUnit to its own version, which would mix the platform engine of the BOM with the launcher of our
// version catalog -> NoClassDefFoundError OutputDirectoryCreator. Let the catalog win.
extra["junit-jupiter.version"] = libs.versions.org.junit.get()
// Same for Groovy: Boot 4 manages Groovy 5, which would mix the Groovy 5 modules (json, xml, templates, ...) with
// the Groovy 4 core of our catalog. Groovy 5 is a separate step (major-upgrades.md, Phase 3).
extra["groovy.version"] = libs.versions.org.apache.groovy.get()
// Boot 4.1.1 managed freemarker 2.3.34 (CVE-2026-84939); keep the version of the catalog, which may be newer than the BOM.
extra["freemarker.version"] = libs.versions.org.freemarker.get()

configurations.all {
    // See buildlogic.pf-module-conventions: Jackson 2 only until the Jackson 3 migration.
    exclude(group = "org.springframework.boot", module = "spring-boot-starter-jackson")
}

tasks.withType<Test> {
    useJUnitPlatform() // JUnit Jupiter. Same as buildlogic.pf-module-conventions does for the other modules.
}

springBoot {
    mainClass.set("org.projectforge.start.ProjectForgeApplication")
}

val kotlinVersion = libs.versions.org.jetbrains.kotlin.get() // Current version.
val kotlinxCoroutinesVersion = libs.versions.org.jetbrains.kotlinx.coroutines.core.get() // Current version.

val jacksonVersion = libs.versions.com.fasterxml.jackson.asProvider().get()
val springVersion = libs.versions.org.springframework.spring.get()
val springBootVersion = libs.versions.org.springframework.boot.get()
val springSecurityVersion = libs.versions.org.springframework.security.get()
val springDataVersion = libs.versions.org.springframework.data.get()
val apacheTomcatVersion = libs.versions.org.apache.tomcat.embed.get()
val kotlinCompilerDependency = configurations.create("kotlinCompilerDependency")
val kotlinCompilerDependencies = mutableListOf<String>()

// Plugins developed outside of this repository (dev-docs/external-plugins.md), joining the
// boot jar, bootRun and the generators as binaries: -Ppf.extraPlugins=<jar or directory of jars>[,...] (relative to
// the root project) or the environment variable PF_EXTRA_PLUGINS. A plugin brings its own libraries, which aren't in
// ProjectForge, as further jars.
val extraPluginJars = (providers.gradleProperty("pf.extraPlugins").orNull
    ?: providers.environmentVariable("PF_EXTRA_PLUGINS").orNull)
    ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
    ?.flatMap { path ->
        val file = rootProject.file(path)
        require(file.exists()) { "pf.extraPlugins: '$file' doesn't exist." }
        if (file.isDirectory) file.listFiles { f -> f.extension == "jar" }.orEmpty().sortedBy { it.name } else listOf(file)
    }.orEmpty()

// Plugins pinned in plugins-bin/*.properties (version, url, sha256 of a jar attached to a GitHub release, written by
// "pfDev.sh release"): downloaded and verified for the boot jar only, so a community build from the sources has them as
// well. Not for bootRun, tests and generators (a jar of the last release might not fit a newer snapshot); those use
// pf.extraPlugins, which also wins over a pin of the same jar name.
abstract class DownloadPinnedPlugins : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val pinFiles: ConfigurableFileCollection

    /** Names of jars of pf.extraPlugins, they win over the pin of the same plugin (<name>.properties, projectforge-plugin-<name>-<version>.jar). */
    @get:Input
    abstract val skipNames: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun download() {
        val dir = outputDir.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        pinFiles.files.sortedBy { it.name }.forEach { pinFile ->
            val pin = Properties().apply { pinFile.inputStream().use { load(it) } }
            val url = requireNotNull(pin.getProperty("url")) { "${pinFile.name}: url is missing." }
            val expected = requireNotNull(pin.getProperty("sha256")) { "${pinFile.name}: sha256 is missing." }.lowercase()
            val name = url.substringAfterLast('/')
            val plugin = pinFile.nameWithoutExtension
            val replacedBy = skipNames.get().firstOrNull { it == name || it.startsWith("projectforge-plugin-$plugin-") }
            if (replacedBy != null) {
                logger.lifecycle("Pinned plugin $plugin ($name) replaced by pf.extraPlugins: $replacedBy")
                return@forEach
            }
            val target = File(dir, name)
            URI(url).toURL().openStream().use { input -> target.outputStream().use { input.copyTo(it) } }
            val actual = MessageDigest.getInstance("SHA-256").digest(target.readBytes()).joinToString("") { "%02x".format(it) }
            if (actual != expected) {
                target.delete()
                throw GradleException("${pinFile.name}: $url has the sha256 $actual, expected $expected.")
            }
        }
    }
}

val pinnedPluginsDir = layout.buildDirectory.dir("pinned-plugins")
val pinFileList = rootProject.file("plugins-bin").listFiles { f -> f.extension == "properties" }.orEmpty().sortedBy { it.name }
val downloadPinnedPlugins = tasks.register<DownloadPinnedPlugins>("downloadPinnedPlugins") {
    pinFiles.from(pinFileList)
    skipNames.set(extraPluginJars.map { it.name })
    outputDir.set(pinnedPluginsDir)
}

dependencies {
    implementation(project(":projectforge-rest"))
    implementation(project(":projectforge-carddav"))
    implementation(project(":projectforge-idp"))
    implementation(project(":org.projectforge.plugins.datatransfer"))
    implementation(project(":org.projectforge.plugins.ihk"))
    implementation(project(":org.projectforge.plugins.licensemanagement"))
    implementation(project(":org.projectforge.plugins.liquidityplanning"))
    implementation(project(":org.projectforge.plugins.marketing"))
    implementation(project(":org.projectforge.plugins.memo"))
    implementation(project(":org.projectforge.plugins.merlin"))
    implementation(project(":org.projectforge.plugins.banking"))
    implementation(project(":org.projectforge.plugins.skillmatrix"))
    implementation(project(":org.projectforge.plugins.todo"))
    if (extraPluginJars.isNotEmpty()) {
        runtimeOnly(files(extraPluginJars))
    }
    testImplementation(project(":projectforge-commons-test"))
    testImplementation(libs.org.mockito.core)
    testImplementation(libs.org.mockito.junit.jupiter)
    testImplementation(libs.org.mockito.kotlin)
    // This module doesn't apply buildlogic.pf-module-conventions (that plugin's java-library,
    // group/version and resolutionStrategy would clash with the Spring Boot setup below), so the
    // JUnit engine and launcher have to be declared here. Without them no test of this module
    // runs at all, see the useJUnitPlatform() call below.
    testImplementation(libs.org.junit.jupiter.engine)
    testImplementation(libs.org.junit.platform.launcher)

    // Kotlin jars for scripting, must be extracted in fat jar.
    kotlinCompilerDependencies.add("org.jetbrains.kotlin:kotlin-reflect:$kotlinVersion")
    kotlinCompilerDependencies.add("org.jetbrains.kotlin:kotlin-stdlib:$kotlinVersion")
    kotlinCompilerDependencies.add("org.jetbrains.kotlin:kotlin-stdlib-common:$kotlinVersion")
    kotlinCompilerDependencies.add("org.jetbrains.kotlin:kotlin-compiler-embeddable:$kotlinVersion")
    kotlinCompilerDependencies.add("org.jetbrains.kotlin:kotlin-script-runtime:$kotlinVersion")
    kotlinCompilerDependencies.add("org.jetbrains.kotlin:kotlin-scripting-common:$kotlinVersion")
    kotlinCompilerDependencies.add("org.jetbrains.kotlin:kotlin-scripting-jvm:$kotlinVersion")
    kotlinCompilerDependencies.add("org.jetbrains.kotlin:kotlin-scripting-jvm-host:$kotlinVersion")
    kotlinCompilerDependencies.add("org.jetbrains.kotlin:kotlin-scripting-compiler-embeddable:$kotlinVersion")
    kotlinCompilerDependencies.add("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:$kotlinxCoroutinesVersion")
    kotlinCompilerDependencies.forEach {
        kotlinCompilerDependency(it) // Add this dependency for handling and exclusion in bootJar task.
        implementation(it)           // Add this dependency for usage in the application.
    }

    // Force the following dependencies to avoid downgrades:
    implementation("org.apache.tomcat:tomcat-annotations-api:$apacheTomcatVersion")
    implementation("org.apache.httpcomponents.core5:httpcore5:${libs.versions.org.apache.httpcomponents.core5.get()}")
    implementation("org.apache.httpcomponents.core5:httpcore5-h2:${libs.versions.org.apache.httpcomponents.core5.get()}")

    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-toml:$jacksonVersion")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:$jacksonVersion")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jdk8:$jacksonVersion")
    implementation("com.fasterxml.jackson.module:jackson-module-parameter-names:$jacksonVersion")

    implementation("org.springframework.boot:spring-boot-starter-jdbc:$springBootVersion")
    // Boot 4 split the auto-configurations into modules. Flyway (spring.flyway.*), RestTemplateBuilder, web security
    // (HttpSecurity of SpringSecurityConfig/GatewaySecurityConfig) and OAuth2 login (spring.security.oauth2.client.*) need theirs:
    implementation("org.springframework.boot:spring-boot-flyway:$springBootVersion")
    implementation(libs.org.springframework.boot.restclient)
    implementation("org.springframework.boot:spring-boot-security:$springBootVersion")
    implementation("org.springframework.boot:spring-boot-security-oauth2-client:$springBootVersion")
    implementation("org.springframework.boot:spring-boot-starter-reactor-netty:$springBootVersion")
    implementation("org.springframework.boot:spring-boot-starter-tomcat:$springBootVersion")
    implementation("org.springframework.data:spring-data-jpa:$springDataVersion")
    implementation("org.springframework.data:spring-data-commons:$springDataVersion")

    implementation(libs.org.yaml.snakeyaml)
    implementation(libs.com.zaxxer.hikaricp)
    implementation("org.springframework.security:spring-security-config:$springSecurityVersion")
    implementation("org.springframework.security:spring-security-core:$springSecurityVersion")
    implementation("org.springframework.security:spring-security-crypto:$springSecurityVersion")
    implementation("org.springframework.security:spring-security-oauth2-client:$springSecurityVersion")
    implementation("org.springframework.security:spring-security-oauth2-jose:$springSecurityVersion")
    implementation("org.springframework.security:spring-security-web:$springSecurityVersion")
    implementation("org.springframework:spring-aop:$springVersion")
    implementation("org.springframework:spring-beans:$springVersion")
    implementation("org.springframework:spring-core:$springVersion")
    implementation("org.springframework:spring-expression:$springVersion")
    implementation("org.springframework:spring-jdbc:$springVersion")
    implementation("org.springframework:spring-web:$springVersion")
    implementation("org.springframework:spring-webflux:$springVersion")

    // Logging:
    implementation(libs.ch.qos.logback.classic)
    implementation(libs.ch.qos.logback.core)
    implementation(libs.org.slf4j.api)
    implementation(libs.org.slf4j.jul.to.slf4j)
    implementation(libs.org.slf4j.jcl.over.slf4j)
    implementation(libs.org.apache.logging.log4j.api)
    implementation(libs.org.apache.logging.log4j.to.slf4j)
    implementation(libs.org.jetbrains.kotlinx.coroutines.slf4j)

    implementation(libs.com.fasterxml.jackson.core.annotations)
    implementation(libs.com.fasterxml.jackson.core)
    implementation(libs.com.fasterxml.jackson.core.databind)
    implementation(libs.com.fasterxml.jackson.dataformat.cbor)
    implementation(libs.com.fasterxml.jackson.datatype.hibernate7)
    implementation(libs.com.fasterxml.jackson.datatype.jsr310)
    implementation(libs.com.fasterxml.jackson.module.kotlin)
    implementation(libs.com.google.zxing.core)
    implementation(libs.com.google.zxing.javase)
    implementation(libs.com.googlecode.ez.vcard)
    implementation(libs.org.freemarker)
    implementation(libs.com.googlecode.gson)
    implementation(libs.com.thoughtworks.xstream)
    implementation(libs.com.webauthn4j.core)
    /*implementation(libs.com.webauthn4j.spring.security.core) {
        exclude("org.springframework")
        exclude("org.springframework.security")
        exclude("org.springframework.boot")
    }*/
    implementation(libs.commons.beanutils)
    implementation(libs.commons.io)
    implementation(libs.de.micromata.merlin.core)
    implementation(libs.fr.opensagres.xdocrepor.poi.xwpf.converter.pdf)
    implementation(libs.io.github.oshai.kotlin.logging)
    implementation(libs.jakarta.activation.api)
    implementation(libs.jakarta.annotation.api)
    implementation(libs.jakarta.persistence.api)
    implementation(libs.jakarta.servlet.api)
    implementation(libs.jakarta.validation.api)
    implementation(libs.jboss.logging)
    implementation(libs.joda.time.joda.time)
    implementation(libs.org.eclipse.angus.jakarta.mail)
    implementation(libs.org.jetbrains.kotlinx.coroutines.core)
    implementation(libs.net.lingala.zip4j.zip4j)
    implementation(libs.net.sf.mpxj) {
        // Only needed by mpxj readers (sqlite/Access/GUI), we only write MPX/MSPDI:
        exclude(group = "org.xerial", module = "sqlite-jdbc")
        exclude(group = "com.healthmarketscience.jackcess", module = "jackcess")
        exclude(group = "com.jgoodies", module = "jgoodies-binding")
    }
    implementation(libs.org.apache.commons.collections4)
    implementation(libs.org.apache.commons.lang3)
    implementation(libs.org.apache.commons.text)
    implementation(libs.org.apache.httpcomponents.client5.httpclient5)
    implementation(libs.org.apache.tomcat.embed.core)
    implementation(libs.org.apache.tomcat.embed.websocket)
    implementation(libs.org.apache.tomcat.embed.el)
    implementation(libs.org.apache.poi)
    implementation(libs.org.apache.poi.ooxml)
    implementation(libs.org.apache.poi.ooxml.full)
    implementation(libs.org.apache.xmlgraphics.batik.codec)
    implementation(libs.org.apache.xmlgraphics.batik.constants)
    implementation(libs.org.apache.xmlgraphics.batik.dom)
    implementation(libs.org.apache.xmlgraphics.batik.svg.dom)
    implementation(libs.org.apache.xmlgraphics.fop)
    implementation(libs.org.apache.xmlgraphics.commons)
    implementation(libs.org.bouncycastle.bcprov.jdk18on)
    implementation(libs.org.dom4j)
    implementation(libs.org.flywaydb.core)
    implementation(libs.org.flywaydb.database.hsqldb)
    implementation(libs.org.flywaydb.database.postgresql)
    implementation(libs.org.hibernate.orm.core)
    implementation(libs.org.apache.lucene.backward.codecs)
    implementation(libs.org.hibernate.search.backend.lucene)
    implementation(libs.org.hibernate.search.mapper.orm)
    implementation(libs.org.hibernate.validator)
    implementation(libs.org.hsqldb.hsqldb)
    implementation(libs.org.jfree.jfreechart)
    implementation(libs.org.mnode.ical4j.ical4j)
    implementation(libs.org.postgresql)
    implementation(libs.org.reflections)
    implementation(libs.org.springframework.boot)
    implementation(libs.org.springframework.boot.autoconfigure)
    implementation(libs.org.springframework.boot.dependencies)
    implementation(libs.org.springframework.boot.starter)
    implementation(libs.org.springframework.boot.starter.data.jpa)
    implementation(libs.org.springframework.boot.jackson2)
    implementation(libs.org.springframework.boot.starter.logging)
    implementation(libs.org.springframework.boot.starter.webmvc)
    implementation(libs.org.springframework.boot.starter.webflux)
    implementation(libs.org.springframework.spring.context)
    implementation(libs.org.springframework.spring.orm)
    implementation(libs.org.springframework.spring.tx)
    implementation(libs.org.springframework.spring.webmvc)
    implementation(libs.se.sawano.java.alphanumeric.comparator)
}

sourceSets {
    named("main") {
        resources {
            srcDir(project(":projectforge-next").layout.buildDirectory.dir("resources/main"))
        }
    }
}

val kotlinCompilerDependencyFiles = kotlinCompilerDependency.map { it.name }

tasks.withType<Test> {
    useJUnitPlatform()
    // The generators tell the entities of the plugins developed outside of this repository by their jars.
    systemProperty("pf.extraPluginJars", extraPluginJars.joinToString(",") { it.absolutePath })
}

tasks.named<Test>("test") {
    // GenerateChangelogMainTest and SiteTranslationTest check the changelog and the website: a change there has to
    // run them again instead of leaving the tests up to date.
    inputs.files(rootProject.fileTree("site") {
        exclude("_site/**", "node_modules/**", ".jekyll-cache/**", "assets/css/main.css", "_data/binaries.json")
    }).withPropertyName("site").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.file("changelog")).withPropertyName("changelog").withPathSensitivity(PathSensitivity.RELATIVE)
    // GenerateAppI18nMessagesTest scans the sources of the app and compares its generated catalogs.
    inputs.files(rootProject.fileTree("projectforge-app") {
        include("src/**/*.ts", "src/**/*.tsx", "assets/i18n/**")
        exclude("node_modules/**")
    }).withPropertyName("appI18n").withPathSensitivity(PathSensitivity.RELATIVE)
    // AppTsApiContractTest (projectforge-app: contract file, the TypeScript interfaces of the api in
    // projectforge-shared) compares the api the app reads with the server.
    inputs.files(rootProject.fileTree("projectforge-app") {
        include("test/contract/**")
    }).withPropertyName("tsAppApiContract").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(rootProject.fileTree("projectforge-shared") {
        include("src/rs/**")
    }).withPropertyName("sharedApiTypes").withPathSensitivity(PathSensitivity.RELATIVE)
}

tasks.named("processResources") {
    dependsOn(":projectforge-next:npmBuild", ":projectforge-next:copyNextBuild")
}

// Optional JVM and JVM args of the app run by bootRun only (not Gradle's own JVM), e.g. a JetBrains Runtime with
// HotswapAgent (bin/pfDev.sh run): a toolchain of that version and vendor, found by Gradle's toolchain detection
// (org.gradle.java.installations.paths). The JVM args are separated by newlines, so paths may contain spaces.
tasks.named<BootRun>("bootRun") {
    // The setup wizard of a new home directory asks on the console; without this the forked JVM has no input at all
    // (the wizard then runs through with its defaults).
    standardInput = System.`in`
    providers.gradleProperty("pfBootRunJavaVersion").orNull?.let { version ->
        val vendorName = providers.gradleProperty("pfBootRunJavaVendor").orNull
        javaLauncher.set(javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(version))
            vendorName?.let { vendor.set(JvmVendorSpec.matching(it)) }
        })
    }
    providers.gradleProperty("pfBootRunJvmArgs").orNull?.let { args ->
        jvmArgs(args.lines().filter { it.isNotBlank() })
    }
    // pfBootRunProjectClasses: the jars of the other modules (build/libs) are replaced by their class and resource
    // dirs, so classes compiled after the start (new ones, or not loaded yet) come from there and not from the old
    // jar (hot code replacement, bin/pfDev.sh reload). Replaced, not added: classes found twice would be scanned twice.
    if (providers.gradleProperty("pfBootRunProjectClasses").isPresent) {
        val runtimeClasspath = classpath
        val root = rootDir
        classpath = files(provider {
            runtimeClasspath.files.flatMap { file ->
                val module = file.parentFile?.parentFile?.parentFile
                if (file.extension != "jar" || file.parentFile?.name != "libs" || module?.startsWith(root) != true ||
                    file.name.contains("-test-fixtures")
                ) {
                    return@flatMap listOf(file)
                }
                val dirs = listOf("classes/kotlin/main", "classes/java/main", "resources/main")
                    .map { module.resolve("build/$it") }.filter { it.isDirectory }
                if (dirs.any { it.path.contains("/classes/") }) dirs else listOf(file)
            }.distinct()
        })
    }
}

tasks.named<BootJar>("bootJar") {
    dependsOn(":projectforge-next:nextAppJar")
    dependsOn(tasks.named("jar")) // Ensure the plain JAR is built before bootJar
    val nextAppJarProvider = project(":projectforge-next").layout.buildDirectory.file("libs/projectforge-next-${project.version}.jar")
    from(nextAppJarProvider) {
        into("BOOT-INF/lib") // Insert the next.js app jar into the boot jar.
    }
    if (pinFileList.isNotEmpty()) {
        dependsOn(downloadPinnedPlugins)
        from(pinnedPluginsDir) {
            include("*.jar")
            into("BOOT-INF/lib") // Plugins of other repositories, pinned in plugins-bin.
        }
    }
    exclude(kotlinCompilerDependencyFiles.map { "**/$it" }) // Exclude these jar, they're already contained as extracted files.
    // Gradle 9 sorts archive entries by default. Boot's sorting copy action then reads the zipTree entries of the
    // extracted Kotlin compiler jars (see below) after Gradle has closed them -> ClosedChannelException.
    isReproducibleFileOrder = false
}

tasks.withType<Jar> {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from({
        configurations.runtimeClasspath.get().filter {
            // println("it.name=${it.name}")
            kotlinCompilerDependencyFiles.any { file -> it.name.contains(file) }
        }.map { if (it.isDirectory) it else zipTree(it) } // Unpack the jar files.
    })
}

tasks.register("generateGitProperties") {
    // outputs.upToDateWhen { false } // Force execution on each run.
    group = "build"
    description = "Generates a git.properties file with current Git information"

    val propsFile = layout.buildDirectory.file("resources/main/build.properties").get().asFile
    outputs.file(propsFile)

    val rootDirPath = rootDir.absolutePath
    val projectVersion = version.toString()
    val outputFilePath = propsFile.absolutePath
    // Without inputs the file of an earlier build stays up to date, e.g. a release jar with the snapshot version.
    inputs.property("version", projectVersion)
    inputs.property("commit", providers.exec {
        commandLine("git", "rev-parse", "HEAD")
        workingDir = rootDir
    }.standardOutput.asText.map { it.trim() })

    doLast {
        BuildPropertiesGenerator(
            rootDirPath = rootDirPath,
            outputFilePath = outputFilePath,
            projectVersion = projectVersion
        ).generate()
    }
}

// Ensure that the git.properties file is generated before the resources are processed.
tasks.named("processResources") {
    dependsOn("generateGitProperties")
}

description = "projectforge-application"

/** Runs DevelopmentMainForRelease (source headers, i18n sorting, next catalogs and metadata). */
tasks.register<JavaExec>("developmentMainForRelease") {
    group = "development"
    mainClass.set("org.projectforge.development.DevelopmentMainForReleaseKt")
    classpath = sourceSets["test"].runtimeClasspath
    workingDir = rootDir
    systemProperty("pf.extraPluginJars", extraPluginJars.joinToString(",") { it.absolutePath })
}

/**
 * Generates the field metadata of the entities of the plugins given as pf.extraPlugins (not those of this repository)
 * into the directory -Ppf.metadata.out=<dir>, for the frontend of such a plugin (bin/pf.sh metadata there).
 * With -Ppf.metadata.check=true nothing is written: the task fails if a file differs.
 */
tasks.register<JavaExec>("generatePluginMetadata") {
    group = "development"
    mainClass.set("org.projectforge.development.GenerateExternalPluginMetadataMain")
    classpath = sourceSets["test"].runtimeClasspath
    workingDir = rootDir
    systemProperty("pf.extraPluginJars", extraPluginJars.joinToString(",") { it.absolutePath })
    providers.gradleProperty("pf.metadata.out").orNull?.let { systemProperty("pf.metadata.out", rootProject.file(it).absolutePath) }
    providers.gradleProperty("pf.metadata.check").orNull?.let { systemProperty("pf.metadata.check", it) }
}

/**
 * Used by bin/pfDev.sh release: checks the changelog for the release -PreleaseVersion=X.Y.Z, writes its release notes.
 * With -PreleasePublished=true|false a missing entry of the release is assumed to be added (published or not).
 */
tasks.register<JavaExec>("checkReleaseChangelog") {
    group = "development"
    mainClass.set("org.projectforge.development.GenerateChangelogMain")
    classpath = sourceSets["test"].runtimeClasspath
    workingDir = rootDir
    args("--check-release", providers.gradleProperty("releaseVersion").getOrElse(""))
    providers.gradleProperty("releasePublished").orNull?.let { args("--add-release", it) }
}

/**
 * Used by bin/pfDev.sh release: adds the SHA-256 of the built jar of the release -PreleaseVersion=X.Y.Z to its entry
 * of changelog/changelog.json and regenerates the changelog.
 */
tasks.register<JavaExec>("releaseSha256Changelog") {
    group = "development"
    mainClass.set("org.projectforge.development.GenerateChangelogMain")
    classpath = sourceSets["test"].runtimeClasspath
    workingDir = rootDir
    args("--sha256", providers.gradleProperty("releaseVersion").getOrElse(""))
}

/**
 * Used by bin/pfDev.sh github-release: writes the GitHub release notes of the tagged release -PreleaseVersion=X.Y.Z
 * to build/release-notes-X.Y.Z.md.
 */
tasks.register<JavaExec>("releaseNotesChangelog") {
    group = "development"
    mainClass.set("org.projectforge.development.GenerateChangelogMain")
    classpath = sourceSets["test"].runtimeClasspath
    workingDir = rootDir
    args("--release-notes", providers.gradleProperty("releaseVersion").getOrElse(""))
}

/**
 * Used by bin/pfDev.sh changelog-fold: moves changelog/unreleased/ into the release -PreleaseId (default: newest).
 * Used by bin/pfDev.sh release with -PreleaseVersion=X.Y.Z -PreleasePublished=true|false: adds the entry of the
 * release if missing (published or not) and moves changelog/unreleased/ into it.
 */
tasks.register<JavaExec>("foldChangelog") {
    group = "development"
    mainClass.set("org.projectforge.development.GenerateChangelogMain")
    classpath = sourceSets["test"].runtimeClasspath
    workingDir = rootDir
    val published = providers.gradleProperty("releasePublished").orNull
    if (published != null) {
        args("--fold", providers.gradleProperty("releaseVersion").getOrElse(""), "--add-release", published)
    } else {
        args("--fold", providers.gradleProperty("releaseId").getOrElse(""))
    }
}

// Comparison of the answers of the main instance and the gateway (CardDAV, ICS), see dev-docs/HOWTO-TEST-GATEWAY.md.
// ./gradlew :projectforge-application:gatewayCompare [-Pconfig=<file>]
tasks.register<JavaExec>("gatewayCompare") {
    group = "verification"
    description = "Compares the CardDAV and ICS answers of the main instance and the gateway."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("org.projectforge.gateway.compare.GatewayCompareKt")
    args = listOfNotNull(project.findProperty("config") as String?)
}
