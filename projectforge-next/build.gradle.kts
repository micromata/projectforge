plugins {
    id("com.github.node-gradle.node") version "7.1.0"
    id("base") // Adds the 'clean' task.
}

// projectforge-next is a Next.js app built to a static export (output: 'export').
// The build is packaged into the boot jar under /static/next and served by Spring
// side-by-side with the legacy React app (see WebApplicationConfig / Constants.NEXT_APP_PATH).
// This module contributes only build artifacts; it has no Kotlin/Java sources.

node {
    // Same npm major as for local development: an older npm rewrites package-lock.json (e.g. drops the libc
    // fields) on every install. npm 12 needs Node ^22.22.2 || ^24.15.0 || >=26.
    version.set("26.11.1")
    npmVersion.set("12.2.0")
    download.set(true)
    workDir.set(layout.projectDirectory.dir("node/nodejs"))
    npmWorkDir.set(layout.projectDirectory.dir("node/npm"))
    nodeProjectDir.set(file(layout.projectDirectory.dir(".").asFile.absolutePath))
}

tasks.named<Delete>("clean") {
    delete(
        file("node"),
        file("node_modules"),
        file("out"),
        file(".next"),
        layout.buildDirectory
    )
}

tasks {
    named<com.github.gradle.node.npm.task.NpmTask>("npmInstall") {
        group = "build"
        description = "Installs npm dependencies"
        // No args: this task already runs `npm install` (NpmInstallTask sets npmCommand itself and
        // NpmTask appends args). An args entry of "install" made it `npm install install`, which
        // installs the npm package named "install" and saves it to package.json on every build.
        // Runs if node_modules is missing or older than package.json/package-lock.json (npm rewrites its
        // hidden lockfile node_modules/.package-lock.json on every install). Checking only for a missing
        // node_modules let a dependency added on another branch go uninstalled after a merge.
        val nodeModulesDir = layout.projectDirectory.dir("node_modules")
        val hiddenLockfile = nodeModulesDir.file(".package-lock.json")
        val manifests = listOf(layout.projectDirectory.file("package.json"), layout.projectDirectory.file("package-lock.json"))
        onlyIf {
            val installed = hiddenLockfile.asFile
            !installed.exists() || manifests.any { it.asFile.lastModified() > installed.lastModified() }
        }
        outputs.dir(project.layout.projectDirectory.dir("node_modules"))
    }

    register<com.github.gradle.node.npm.task.NpmTask>("npmBuild") {
        group = "build"
        description = "Builds the Next.js static export (output: 'export' -> out/)"
        args.set(listOf("run", "build"))
        dependsOn("npmInstall")

        // Track the whole project rather than a hand-picked list of sources: build-relevant config
        // (tsconfig.json, postcss.config.mjs, ...) is easy to forget, and missing an input means a
        // stale build silently passes. Excludes cover outputs, caches and non-build files.
        inputs.files(
            fileTree(layout.projectDirectory) {
                exclude(
                    "node/**",
                    "node_modules/**",
                    "out/**",
                    ".next/**",
                    "build/**",
                    "_parked/**",
                    // The e2e suite and its reports aren't part of the export; a run would otherwise
                    // invalidate the build it tests.
                    "e2e/**",
                    "playwright-report/**",
                    "blob-report/**",
                    "test-results/**",
                    "**/*.md",
                    "tsconfig.tsbuildinfo",
                    // Written by the build itself (scripts/pf-build-id.mjs).
                    ".pf-build-id",
                    ".gitignore",
                    ".prettierignore",
                    ".prettierrc",
                    "eslint.config.mjs",
                    "build.gradle.kts",
                )
            }
        ).withPropertyName("projectSources")
        // The TypeScript shared with the app (@projectforge/shared, a symlink in node_modules), compiled into the export.
        inputs.files(rootProject.fileTree("projectforge-shared") { exclude("node_modules/**", "**/*.md") })
            .withPropertyName("sharedSources")
        outputs.dir("out")
    }

    // Sync, not Copy: the export's file names carry content hashes, so a Copy kept the chunks of every
    // earlier build in static/next and they all went into the jar.
    register<Sync>("copyNextBuild") {
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
        group = "build"
        description = "Copies the Next.js static export to /static/next in the build resources"
        dependsOn("npmBuild")
        from(file("out"))
        into(layout.buildDirectory.dir("resources/main/static/next"))
        inputs.dir("out")
        outputs.dir(layout.buildDirectory.dir("resources/main/static/next"))
    }

    register<Jar>("nextAppJar") {
        group = "build"
        description = "Package the Next.js static export as a JAR (served from /static/next)"
        archiveBaseName.set("projectforge-next")
        archiveVersion.set(project.version.toString())
        destinationDirectory.set(layout.buildDirectory.dir("libs"))

        from(file("out")) {
            into("static/next")
        }
        dependsOn("copyNextBuild")
    }

    named("build") {
        dependsOn("copyNextBuild")
    }
}

description = "projectforge-next"
