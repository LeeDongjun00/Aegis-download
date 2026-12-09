plugins { id("com.android.application") }

android {
    ndkVersion = "28.2.13676358"
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "3.22.1"
    }
    buildFeatures { aidl = true }
    namespace = "dev.dualos.aegis"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        testInstrumentationRunner = "dev.dualos.aegis.DeviceChecks"
        externalNativeBuild.cmake {
            listOf("CHDR" to "libchdr-72db197125ab29f1ef3bec4066884ec0e10851c8", "YARA" to "yara-4.5.5").forEach { (name, folder) ->
                val cached = rootProject.file(".tools/aegis-native/$folder")
                if (cached.isDirectory) arguments += "-DFETCHCONTENT_SOURCE_DIR_$name=${cached.absolutePath.replace('\\','/')}"
            }
        }
        applicationId = "dev.dualos.aegis"
        minSdk = 30
        targetSdk = 36
        versionCode = 5
        versionName = "0.5.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            it.systemProperty("user.home", rootProject.file(".tools/test-home").absolutePath)
        }
    }
}
dependencies {
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.12")
    implementation("androidx.activity:activity:1.13.0")
    val signingJar = gradle.gradleUserHomeDir.resolve("caches/modules-2/files-2.1/com.android.tools.build/apksig/8.7.3/f005788487574c7d6ba23dea63bf8cb3a4f164a6/apksig-8.7.3.jar")
    if (gradle.startParameter.isOffline && signingJar.isFile) {
        implementation(files(signingJar))
    } else {
        implementation("com.android.tools.build:apksig:8.7.3")
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
