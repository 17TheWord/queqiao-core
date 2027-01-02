dependencies {
    api("com.google.code.gson:gson:${property("gsonVersion")}")
}

mavenPublishing.pom { description.set("Shared JSON serialization and log redaction") }
