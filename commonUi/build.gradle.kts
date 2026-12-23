/*
 * The UI both applications draw from: the parts that are the same code on the
 * phone, the television and the desktop.
 *
 * It exists so a fix in one of these files lands in both applications, instead
 * of being ported by hand whenever somebody remembers. Only files that were
 * byte-identical in :sharedUi and :desktopUi live here; anything that differs
 * stays duplicated in both, untouched.
 *
 * Like :sharedUi, both targets are JVMs, so the code sits in jvmSharedMain
 * rather than commonMain: it may use the JDK, which commonMain would not allow.
 *
 * The resource class is this module's own
 * (com.music.bitchord.commonui.resources), with its own small catalogue: only
 * the keys the files that moved actually use. :sharedUi and :desktopUi keep
 * their full trees and their own Res classes.
 */
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val cmp = "1.10.3"

/** What the desktop graph resolves; see :sharedUi and :desktopUi. */
val CMP_DESKTOP =
    if (System.getProperty("os.name").contains("Windows", ignoreCase = true)) "1.10.3" else "1.12.0"

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    applyDefaultHierarchyTemplate()

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        // See :sharedUi: the UI is written once against the JDK here rather
        // than in commonMain, and both the phone and the desktop target read it.
        val jvmSharedMain by creating {
            dependsOn(commonMain.get())
        }
        // The tests are plain JUnit over :shared's data classes, so they run on
        // both targets from one place.
        val jvmSharedTest by creating {
            dependsOn(commonTest.get())
        }
        androidMain.get().dependsOn(jvmSharedMain)
        jvmMain.get().dependsOn(jvmSharedMain)
        androidUnitTest.get().dependsOn(jvmSharedTest)
        jvmTest.get().dependsOn(jvmSharedTest)

        commonMain.dependencies {
            api(project(":shared"))
            api("org.jetbrains.compose.runtime:runtime:$cmp")
            api("org.jetbrains.compose.foundation:foundation:$cmp")
            api("org.jetbrains.compose.animation:animation:$cmp")
            api("org.jetbrains.compose.ui:ui:$cmp")
            api("org.jetbrains.compose.material3:material3:1.7.3")
            api("org.jetbrains.compose.material:material-icons-extended:1.7.3")
            api("org.jetbrains.compose.components:components-resources:$cmp")
            api("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
            api("io.coil-kt.coil3:coil-compose:3.0.4")
            api("dev.chrisbanes.haze:haze:1.3.1")
            api("dev.chrisbanes.haze:haze-materials:1.3.1")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
        }
        // Compiled against what the desktop actually resolves, not the phone's
        // pin — see the CMP_DESKTOP comment.
        jvmMain.dependencies {
            api("org.jetbrains.compose.ui:ui-desktop:$CMP_DESKTOP")
        }
        jvmSharedTest.dependencies {
            implementation(kotlin("test"))
            implementation("junit:junit:4.13.2")
        }
        androidMain.dependencies {
            // The phone's own versions, so nothing here moves them.
            implementation("androidx.activity:activity-compose:1.9.3")
            implementation("androidx.core:core-ktx:1.15.0")
            implementation("androidx.appcompat:appcompat:1.7.0")
            implementation("androidx.palette:palette-ktx:1.0.0")
        }
    }
}

android {
    namespace = "com.music.bitchord.commonui"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.music.bitchord.commonui.resources"
    generateResClass = always
}
