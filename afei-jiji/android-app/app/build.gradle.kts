import java.security.MessageDigest

/* Copyright (C) 2022 The Android Open Source Project
 * Licensed under the Apache License, Version 2.0.
 * Modified for 啊飞记记: identity, supported SDKs, storage, networking and verification.
 * Full license: ../licenses/architecture-templates-APACHE-2.0.txt
 */
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.hilt.gradle)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}
// Android's JNI binary cannot be loaded by the Linux JVM running Robolectric.
// Extract the matching vendor-built JVM binary without adding duplicate driver classes.
val hostSqlite by configurations.creating { isTransitive = false }
val hostSqliteDirectory = layout.buildDirectory.dir("host-sqlite")
val extractHostSqlite by tasks.registering(Sync::class) {
    from(provider { zipTree(hostSqlite.singleFile) }) { include("natives/linux_x64/libsqliteJni.so"); eachFile { path = name } }
    includeEmptyDirs = false
    into(hostSqliteDirectory)
}
tasks.withType<Test>().configureEach {
    dependsOn(extractHostSqlite)
    // Each Robolectric test class owns a classloader; JNI libraries cannot be shared across them.
    forkEvery = 1
    jvmArgs("-Djava.library.path=" + rootProject.file("../.android-dev/asr/host-libs").absolutePath)
    systemProperty("afei.speech.root", rootProject.file("../.android-dev/asr").absolutePath)
    systemProperty("androidx.sqlite.driver.bundled.path", hostSqliteDirectory.get().asFile.absolutePath)
    systemProperty("androidx.sqlite.driver.bundled.name", "libsqliteJni.so")
    systemProperty("afei.ui.captureDirectory", layout.buildDirectory.dir("reports/native-ui").get().asFile.absolutePath)
    systemProperty("afei.schemas", file("schemas").absolutePath)
}
android {
    namespace = "cn.afei.jiji"
    compileSdk = 37
    defaultConfig {
        applicationId = "cn.afei.jiji"
        minSdk = 26
        targetSdk = 36
        versionCode = 15
        versionName = "1.0.0-rc15"
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    buildFeatures { compose = true; buildConfig = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.systemProperty("robolectric.dependency.repo.url", System.getenv("AFEI_MAVEN_PROXY")?.let { "$it/central" } ?: "https://repo.maven.apache.org/maven2")
            test.maxHeapSize = "2g"
        }
    }
    sourceSets.getByName("main").assets.srcDir(rootProject.file("../.android-dev/asr/assets"))
    androidResources { noCompress += "onnx" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
fun runtimeInventoryLines(): List<String> = configurations.getByName("releaseRuntimeClasspath").resolvedConfiguration.resolvedArtifacts.map { artifact ->
    val id = artifact.moduleVersion.id
    val hash = MessageDigest.getInstance("SHA-256").digest(artifact.file.readBytes()).joinToString("") { "%02x".format(it) }
    listOf(id.group, id.name, id.version, artifact.file.name, hash).joinToString("\t")
}.distinct().sorted()
tasks.register("writeDependencyInventory") {
    val inventory = layout.buildDirectory.file("reports/dependencies/release-runtime.tsv")
    outputs.file(inventory)
    outputs.upToDateWhen { false }
    doLast {
        val rows = runtimeInventoryLines()
        inventory.get().asFile.apply { parentFile.mkdirs(); writeText("group\tartifact\tversion\tfile\tsha256\n" + rows.joinToString("\n") + "\n") }
    }
}
val verifyDependencyNotices = tasks.register("verifyDependencyNotices") {
    doLast {
        val expected = rootProject.file("licenses/release-runtime.tsv").readLines().drop(1).filter(String::isNotBlank).toSet()
        val actual = runtimeInventoryLines().toSet()
        check(expected == actual) { "Release runtime dependencies changed. Generate the inventory and run tools/build_notices.py before packaging." }
        check(file("src/main/assets/open-source-notices.txt").readText().contains(rootProject.file("licenses/speech-notices.txt").readText())) { "Bundled speech notices are missing" }
        val packaged = file("src/main/assets/open-source-notices.txt").readLines().filter { it.startsWith("component: ") }.map { it.removePrefix("component: ") }.toSet()
        check(packaged == actual.map { it.split('\t').take(3).joinToString(":") }.toSet()) { "Packaged notices do not match the release inventory" }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verifyDependencyNotices) }
dependencies {
    implementation(files(rootProject.file("../.android-dev/asr/sherpa-onnx-2.0.1.aar")))
    add(hostSqlite.name, "androidx.sqlite:sqlite-bundled-jvm:${libs.versions.sqlite.get()}@jar")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    implementation(libs.androidx.sqlite.bundled)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)
    implementation(libs.androidx.work.runtime)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.45.0")
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

