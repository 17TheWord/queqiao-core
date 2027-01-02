package io.github.theword.queqiao.core.platform;

import io.github.theword.queqiao.core.logging.Logger;

public class TestNativeCommandSource {

    private static final Logger log = Logger.jdk(TestNativeCommandSource.class.getName());

    public boolean hasPermission(String permission) {
        if (permission.equals("permission")) {
            return true;
        }
        return false;
    }

    public void sendMessage(TestComponent component) {
        log.info("Message sent to command source: {}", component.getJson());
    }

}
