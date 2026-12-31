// 안드로이드 플러그인에 든 코틀린 대신 쓸 판. 아래 compose 플러그인과 같아야 한다
buildscript { dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") } }

plugins {
    id("com.android.application") version "9.5.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
}

android {
    namespace = "app.anima.phone"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "app.anima.phone"
        minSdk = 33
        targetSdk = 35
        versionCode = 10000
        versionName = "1.0.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    // 엔진은 실행 파일이라 설치할 때 풀려 있어야 한다(lib*.so 이름이어야 풀린다)
    packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" } }
    // WebP .pak와 gzip .acov는 이미 압축돼 있어 무압축 저장해 O(1) 랜덤 액세스(openFd)를 지원한다
    androidResources { noCompress += listOf("pak", "acov") }
    sourceSets["main"].jniLibs.directories += layout.buildDirectory.dir("engine-libs").get().asFile.path
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        // 배포용. 코드를 줄이거나 바꾸지 않아 시험한 것과 같게 돈다. 키는 이미 깔린 앱을 그대로 갱신할 수 있게 디버그용과 같은 것을 쓴다(키 파일은 저장소에 없다)
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// Robolectric이 쓰는 안드로이드 런타임. 홈 폴더(~/.m2)에 따로 받지 않게 여기서 받아 넘긴다.
val robolectricSdk = configurations.create("robolectricSdk") { isTransitive = false }

dependencies {
    val bom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation(bom)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core:1.7.0")
    debugImplementation(bom)
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    robolectricSdk("org.robolectric:android-all-instrumented:15-robolectric-14663667-2-i7")
}

// 엔진 실행 파일(engine, 선택적 kagami)과 NPU 라이브러리(Snapdragon 8 Elite Gen 5 / HTP v81): ../runner, ../pkg에서 모은다
val copyEngineLibs = tasks.register<Sync>("copyEngineLibs") {
    into(layout.buildDirectory.dir("engine-libs/arm64-v8a"))
    from("../runner") { include("engine", "kagami"); rename { "libanima_$it.so" } }
    from("../pkg/ort-android/jni/arm64-v8a") { include("libonnxruntime.so") }
    from("../pkg/qnn-runtime-2.53/jni/arm64-v8a") { include("libQnnHtp.so", "libQnnSystem.so", "libQnnHtpV81Stub.so", "libQnnHtpV81Skel.so") }
    doLast {
        val required = listOf("libanima_engine.so", "libonnxruntime.so", "libQnnHtp.so", "libQnnSystem.so", "libQnnHtpV81Stub.so", "libQnnHtpV81Skel.so")
        val missing = required.filterNot { destinationDir.resolve(it).exists() }
        if (missing.isNotEmpty()) logger.warn("경고: $missing 이(가) 없어 이 APK로는 S26U NPU 그림을 만들 수 없습니다. MAINTENANCE.md와 PORTING_S26U.md를 보세요.")
        if (!destinationDir.resolve("libanima_kagami.so").exists()) {
            logger.info("안내: 선택 항목인 libanima_kagami.so가 아직 빌드되지 않았습니다. Kagami-24k 분석을 쓰려면 'REL=1 bash runner/build.sh engine kagami'로 함께 빌드하세요.")
        }
    }
}
tasks.named("preBuild") { dependsOn(copyEngineLibs) }

val copyRobolectricSdk = tasks.register<Copy>("copyRobolectricSdk") {
    from(robolectricSdk)
    into(layout.buildDirectory.dir("robolectric-sdk"))
}

tasks.withType<Test>().configureEach {
    dependsOn(copyRobolectricSdk)
    // 램을 아끼려고 한 묶음씩. Gradle 2GB + 시험 1.5GB. 램이 넉넉하면 -PtestForks=3
    maxParallelForks = providers.gradleProperty("testForks").map { it.toInt() }.getOrElse(1)
    maxHeapSize = "1536m"
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-sdk").get().asFile.path)
    systemProperty("anima.screenshots", layout.buildDirectory.dir("screenshots").get().asFile.path)
    testLogging { events("passed", "failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
