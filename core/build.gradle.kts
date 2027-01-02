val coreProjectVersion = version.toString()

tasks.processResources {
    // 同一工作区从默认版本切换到候选版本时，必须重新生成这个资源。
    val versionProperties = mapOf("coreVersion" to coreProjectVersion)
    inputs.properties(versionProperties)
    filteringCharset = "UTF-8"
    filesMatching("META-INF/io.github.17theword.queqiao/core/version.txt") {
        expand(versionProperties)
    }
}

dependencies {
    api(project(":addon-api"))
    api(project(":common"))
    api(project(":config"))
    api(project(":ws"))
}

tasks.test {
    systemProperty("queqiao.test.projectVersion", coreProjectVersion)
}
