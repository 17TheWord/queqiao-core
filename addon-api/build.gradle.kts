dependencies {
    api(project(":common"))
    api("com.google.code.gson:gson:${property("gsonVersion")}")
}

mavenPublishing.pom {
    description.set("Host-provided extension, lifecycle, platform, protocol and event contracts")
}
