dependencies {
    api(project(":common"))
    api(project(":event"))
    implementation("com.google.code.gson:gson:${property("gsonVersion")}")
    testImplementation(project(":json"))
}

mavenPublishing.pom { description.set("Protocol responses and error codes") }
