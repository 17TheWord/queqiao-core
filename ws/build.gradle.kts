dependencies {
    api(project(":addon-api"))
    api(project(":config"))
    api("org.java-websocket:Java-WebSocket:${property("javaWebSocketVersion")}")
}

mavenPublishing.pom { description.set("WebSocket transport, protocol message handling and reconnect management") }
