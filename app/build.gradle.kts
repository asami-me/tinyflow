// SPDX-License-Identifier: GPL-3.0-or-later
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.tinyflow"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.tinyflow"
        minSdk = 33
        targetSdk = 36
        versionCode = 18
        versionName = "0.17.1"
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        val signing = Properties().apply {
            rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        val store = signing.getProperty("storeFile")?.let { file(it) }
        if (store != null && store.exists()) {
            create("release") {
                storeFile = store
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true }
    sourceSets["main"].jniLibs.directories.add("build/generated/tinyasr")
    sourceSets["androidTest"].assets.directories.add("build/test-audio")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

val revision = "c2e03f26442ab2e4b9e14c3919a85eede2f86d84"
val upstream = rootProject.file("build/tinyasr")
val glue = file("src/main/cpp/tinyflow.c")
val library = layout.buildDirectory.file("generated/tinyasr/arm64-v8a/libtinyflow.so")
val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val sdk = local.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
val ndk = File(System.getenv("ANDROID_NDK_HOME") ?: "$sdk/ndk/28.2.13676358")
val windows = System.getProperty("os.name").startsWith("Windows")
val host = when {
    windows -> "windows-x86_64"
    System.getProperty("os.name").startsWith("Mac") -> "darwin-x86_64"
    else -> "linux-x86_64"
}
val clang = ndk.resolve("toolchains/llvm/prebuilt/$host/bin/" + if (windows) "clang.exe" else "clang")

val compileTinyAsr by tasks.registering {
    inputs.property("revision", revision)
    inputs.file(glue)
    inputs.file(ndk.resolve("source.properties"))
    outputs.file(library)
    doLast {
        upstream.mkdirs()
        fun run(vararg command: String) {
            val process = ProcessBuilder(*command).directory(upstream).inheritIO()
            process.environment()["ANDROID_NDK_HOME"] = ndk.absolutePath
            local.getProperty("cargo.ndk.dir")?.let { tools ->
                process.environment()["PATH"] = tools + File.pathSeparator + System.getenv("PATH")
            }
            check(process.start().waitFor() == 0) { "Failed to run ${command.first()}" }
        }
        // Only retrieve the library and its headers. Language weights are runtime downloads.
        if (!upstream.resolve(".git").exists()) {
            run("git", "init", "-q")
            run("git", "sparse-checkout", "set", "src", "include")
        }
        if (upstream.resolve(".git/HEAD").readText().trim() != revision) {
            run("git", "fetch", "--depth=1", "--filter=blob:none",
                "https://github.com/dkaraush/tinyasr.git", revision)
            run("git", "checkout", "--detach", revision)
        }
        run("git", "diff", "--exit-code", "HEAD", "--", "src", "include", "Cargo.toml")
        run("cargo", "ndk", "-t", "arm64-v8a", "--platform", "33", "build",
            "--release", "--lib", "--features", "c-api")
        val output = library.get().asFile
        output.parentFile.mkdirs()
        run(clang.absolutePath, "--target=aarch64-linux-android33", "-std=c11", "-O2", "-fPIC",
            "-shared", "-Iinclude", "-Werror", "-Wall", "-Wl,-z,defs,-z,max-page-size=16384",
            "-Wl,--exclude-libs,ALL", "-Wl,-soname,libtinyflow.so", glue.absolutePath,
            "target/aarch64-linux-android/release/libtinyasr.a", "-lm", "-ldl", "-llog",
            "-o", output.absolutePath)
    }
}

tasks.named("preBuild") { dependsOn(compileTinyAsr) }
