dependencies {
    api(project(":common"))
    api("com.google.code.gson:gson:${property("gsonVersion")}")
    api("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")
}

mavenPublishing.pom {
    description.set("Host-provided extension, lifecycle, platform, protocol and event contracts")
}
