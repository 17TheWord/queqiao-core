dependencies {
    api("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")
    implementation("com.google.code.gson:gson:${property("gsonVersion")}")
}

mavenPublishing.pom { description.set("Translation file loading and message formatting") }
