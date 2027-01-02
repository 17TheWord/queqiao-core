dependencies {
    api(project(":protocol"))
    api(project(":payload"))
    api(project(":response"))
    api(project(":config"))
    api(project(":event"))
    api("org.java-websocket:Java-WebSocket:${property("javaWebSocketVersion")}")
    api("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")
    implementation(project(":json"))
    implementation(project(":common"))
}

mavenPublishing.pom { description.set("WebSocket transport, protocol message handling and reconnect management") }
