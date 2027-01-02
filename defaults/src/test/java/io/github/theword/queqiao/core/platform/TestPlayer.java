package io.github.theword.queqiao.core.platform;

import io.github.theword.queqiao.core.logging.Logger;
import java.util.UUID;


public class TestPlayer extends TestNativeCommandSource {

    private static final Logger log = Logger.jdk(TestPlayer.class.getName());

    private final String name;
    private final UUID uuid;

    public TestPlayer(String name, UUID uuid) {
        this.name = name;
        this.uuid = uuid;
    }

    public String getName() {
        return name;
    }

    public UUID getUuid() {
        return uuid;
    }

    public void sendMessage(TestComponent component) {
        log.info("Message sent to player {}: {}", name, component.getJson());
    }

}
