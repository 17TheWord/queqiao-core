dependencies {
    api("com.google.code.gson:gson:${property("gsonVersion")}")
    implementation(project(":common"))
    testImplementation(project(":json"))
}

mavenPublishing.pom { description.set("Protocol request payloads") }
