dependencies {
    implementation("com.google.code.gson:gson:${property("gsonVersion")}")
    testImplementation(project(":json"))
}

mavenPublishing.pom { description.set("Server events and player, world and performance models") }
