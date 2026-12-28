import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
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

    // Android and desktop are both JVM, but the default hierarchy gives them no source set in
    // common.
    applyDefaultHierarchyTemplate()

    // tvOS exists only on a macOS host: declaring Apple targets on Linux/Termux
    // makes every configuration pay for a toolchain it cannot use, and the
    // XCFramework can only be linked there anyway. The macOS CI job in
    // .github/workflows/tvos.yml is the build that compiles these targets.
    val appleHost = System.getProperty("os.name").orEmpty().startsWith("Mac")
    if (appleHost) {
        val sharedXcf = XCFramework("Shared")
        listOf(tvosArm64(), tvosSimulatorArm64()).forEach { target ->
            target.binaries.framework {
                // Both the app and the Top Shelf extension link the same
                // `Shared.xcframework`; a static framework keeps the extension
                // from carrying a second copy of the runtime.
                baseName = "Shared"
                isStatic = true
                sharedXcf.add(this)
            }
        }
    }

    sourceSets {
        val jvmSharedMain by creating {
            dependsOn(commonMain.get())
            dependencies {
                // Compile-only: the two applications supply the runtime artifact themselves.
                compileOnly("com.microsoft.onnxruntime:onnxruntime:1.20.0")
                // The network stack the lyrics providers and the YouTube Music
                // client run on, at the phone's versions — both applications
                // now call the same code, so they resolve the same libraries.
                api("io.ktor:ktor-client-core:3.5.2")
                api("io.ktor:ktor-client-okhttp:3.5.2")
                api("io.ktor:ktor-client-websockets:3.5.2")
                // LAN sync: the phone advertises and serves its queue over a WebSocket,
                // the desktop finds it over DNS-SD and follows it.
                api("io.ktor:ktor-server-core:3.5.2")
                api("io.ktor:ktor-server-cio:3.5.2")
                api("io.ktor:ktor-server-websockets:3.5.2")
                api("org.jmdns:jmdns:3.5.12")
                api("io.ktor:ktor-client-content-negotiation:3.5.2")
                api("io.ktor:ktor-serialization-kotlinx-json:3.5.2")
                api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
                api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                api("org.jsoup:jsoup:1.22.2")
                // YouTube stream resolution, as the phone does it: InnerTubeX's
                // client catalog and cipher tiers, NewPipe as the fallback. NewPipe
                // is compile-only because the phone ships a trimmed jar of it.
                api("com.github.MetrolistGroup.innertubex:innertubex:v0.14.0")
                compileOnly("com.github.TeamNewPipe:NewPipeExtractor:v0.26.3")
            }
        }
        androidMain.get().dependsOn(jvmSharedMain)
        jvmMain.get().dependsOn(jvmSharedMain)

        commonMain.dependencies {
            // Models in this module intentionally have no Android or Compose dependency.
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
            // Blend's repository is a StateFlow so both applications observe the
            // saved list; the rest of commonMain still has no coroutine need.
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation("com.squareup.okhttp3:mockwebserver:5.3.2")
            // NewPipe is compileOnly for the applications, which ship its runtime
            // jar themselves; the JVM tests need it too for media request checks.
            implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.3")
        }
        if (appleHost) {
            tvosMain.dependencies {
                // The TV data layer is Ktor's Darwin engine and the same
                // serialization the phone's responses use; nothing here is
                // reachable from the JVM-only sources.
                api("io.ktor:ktor-client-core:3.5.2")
                api("io.ktor:ktor-client-darwin:3.5.2")
                api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
                api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            }
        }
    }
}

android {
    namespace = "com.music.bitchord.shared"
    compileSdk = 36
    // Without a minSdk the library's manifest has no <uses-sdk>, which the
    // manifest merger reads as targetSdk < 4 and answers by granting every app
    // that depends on it READ_PHONE_STATE — a permission nothing here uses.
    defaultConfig {
        minSdk = 26
    }
}
