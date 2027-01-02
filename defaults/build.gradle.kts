dependencies {
    api(project(":addon-api"))
    api(project(":config"))
    implementation("org.yaml:snakeyaml:${property("snakeyamlVersion")}")
}

mavenPublishing.pom {
    description.set("Built-in protocol APIs, server status and dynamic command services")
}
