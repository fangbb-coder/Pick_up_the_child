plugins {
    id("org.jetbrains.kotlin.jvm")
}

// 不用 jvmToolchain(17)：系统 JAVA_HOME 可能是 JDK 21，硬指定工具链会直接失败。
// 改成只锁字节码目标版本，用哪个 JDK 跑 Gradle 都能编。
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test>().configureEach {
    // 路径含中文时 Gradle 测试 worker 解析 classpath 里的 file: URL 会失败，强制 UTF-8
    jvmArgs("-Dfile.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8")
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
    }
}
