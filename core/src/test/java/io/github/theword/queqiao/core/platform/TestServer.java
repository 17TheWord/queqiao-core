package io.github.theword.queqiao.core.platform;

import io.github.theword.queqiao.core.logging.Logger;

public class TestServer {

    private static final Logger log = Logger.jdk(TestServer.class.getName());

    public void broadcast(TestComponent component) {
        log.info("Broadcasting message: {}", component.getJson());
    }

}
