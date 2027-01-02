package io.github.theword.queqiao.core.protocol;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.payload.BasePayload;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProtocolRouterTest {
    @Test
    void emptyRouterDistinguishesMissingAndUnknownApi() {
        ProtocolRouter router = new ProtocolRouter(Logger.jdk("test"), Collections.emptyList());
        assertEquals(400, router.route(new BasePayload()).getCode());
        assertEquals(404, router.route(new BasePayload("unknown", null, null)).getCode());
    }
}
