// DeskShuttle 앱 SDK (Kotlin Multiplatform): Android · iOS(XCFramework "DeskShuttle") · JVM
// 앱이 긴 편집을 PC 로 넘기고(요청 만들기·링크) 결과를 받아 오는(지켜보기·받음) 일만 한다. 비밀 키는 다루지 않는다 (개발사 서버 몫).
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.mavenPublish)
}

// Maven Central: com.deskshuttle:sdk (네임스페이스 deskshuttle.com DNS 인증). 코드 패키지는 com.ecsoft.deskshuttle.sdk 그대로.
// 올리기: ./gradlew :sdk:publishAndReleaseToMavenCentral  (~/.gradle/gradle.properties 에 Central 토큰·서명 키)
// 한 번 올린 판은 지울 수도 덮어쓸 수도 없으니 version 을 꼭 올린다.
group = "com.deskshuttle"
version = "0.1.1"

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()
    coordinates("com.deskshuttle", "sdk", version.toString())
    pom {
        name.set("DeskShuttle SDK")
        description.set("Kotlin Multiplatform SDK (Android, iOS, JVM) for DeskShuttle: hand long edits from a mobile app to a desktop browser and get the result back.")
        inceptionYear.set("2026")
        url.set("https://deskshuttle.com")
        licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("ecsoft")
                name.set("ECSOFT")
                email.set("support@deskshuttle.com")
                url.set("https://deskshuttle.com")
            }
        }
        scm {
            url.set("https://github.com/ecsoft-team/deskshuttle-sdk")
            connection.set("scm:git:https://github.com/ecsoft-team/deskshuttle-sdk.git")
            developerConnection.set("scm:git:ssh://git@github.com/ecsoft-team/deskshuttle-sdk.git")
        }
    }
}

kotlin {
    jvmToolchain(21)
    explicitApi()

    android {
        namespace = "com.ecsoft.deskshuttle.sdk"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        // 기기 시험 (토큰 보관 등 안드로이드에서만 도는 것): ./gradlew :sdk:connectedAndroidDeviceTest
        withDeviceTestBuilder {}.configure { instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    }

    jvm()

    val xcf = XCFramework("DeskShuttle")
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "DeskShuttle"
            isStatic = true
            xcf.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.serialization.json)          // 양식·결과가 JsonObject
            api(libs.kotlinx.coroutines.core)             // watch() 가 Flow
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
        androidMain.dependencies { implementation(libs.ktor.client.okhttp) }
        iosMain.dependencies { implementation(libs.ktor.client.darwin) }
        jvmMain.dependencies { implementation(libs.ktor.client.cio) }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.androidx.test.runner)
            implementation(libs.androidx.test.junit)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}
