plugins {
    application
    alias(libs.plugins.javafx)
}

dependencies {
    implementation(project(":shared"))

    implementation(libs.jdbi3.core)
    implementation(libs.jdbi3.sqlobject)
    implementation(libs.jcodec)
    implementation(libs.jcodec.javase)
    implementation(libs.hikari)
    implementation(libs.flyway.core)
    implementation(libs.flyway.postgres)
    runtimeOnly(libs.postgresql)

    implementation(libs.slf4j.api)
    runtimeOnly(libs.logback.classic)

    testImplementation(libs.zonky.embedded.postgres)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

val javafxModules = listOf("javafx.controls", "javafx.fxml", "javafx.swing", "javafx.media")

javafx {
    version = libs.versions.javafx.runtime.get()
    modules = javafxModules
}

application {
    mainClass.set("com.dau.labmanagement.server.ServerApp")
}

tasks.withType<Test>().configureEach {
    include("**/*Test.class", "**/*Tests.class", "**/*TestCase.class", "**/*IT.class")
}

// The JavaFX plugin configures application:run, but not custom JavaExec tasks.
fun JavaExec.configureJavaFxRuntime() {
    doFirst {
        val fullClasspath = classpath
        val javafxJars = fullClasspath.filter {
            it.isFile && it.name.startsWith("javafx-") && it.extension == "jar"
        }
        if (javafxJars.isEmpty()) {
            throw GradleException("JavaFX runtime JARs were not found on the task classpath.")
        }

        classpath = project.files(fullClasspath.filterNot { it in javafxJars })
        jvmArgs("--module-path", javafxJars.asPath, "--add-modules", javafxModules.joinToString(","))
    }
}

tasks.register<JavaExec>("demoLogin") {
    group = "application"
    description = "Mở màn hình SC_001 với PostgreSQL nhúng và tài khoản demo"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.dau.labmanagement.server.testsupport.LoginDemoLauncher")
    jvmArgs("-Xmx512m", "-XX:MaxMetaspaceSize=192m", "-XX:+UseSerialGC")
    configureJavaFxRuntime()
}

tasks.register<JavaExec>("captureScreens") {
    group = "verification"
    description = "Xuất ảnh màn hình đăng nhập và dashboard vào build/screenshots"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.dau.labmanagement.server.testsupport.ScreenCaptureTool")
    jvmArgs("-Xmx512m", "-XX:MaxMetaspaceSize=192m", "-XX:+UseSerialGC")
    configureJavaFxRuntime()
}

tasks.register<JavaExec>("robotLogin") {
    group = "verification"
    description = "Chạy SC_001 bằng chuột/bàn phím thật (JavaFX Robot) và chụp ảnh từng bước"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.dau.labmanagement.server.testsupport.RobotLoginDemo")
    jvmArgs("-Xmx512m", "-XX:MaxMetaspaceSize=192m", "-XX:+UseSerialGC")
    configureJavaFxRuntime()
}
