package gratis;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionsTest {
    @Test
    void capacityNeverEvictsAnActiveSessionOrAcceptsCallerChosenTokens() {
        var sessions = new Sessions<Object>();
        var first = sessions.open("-", Object::new);
        assertNull(sessions.open("my-token", Object::new));
        for (int i = 1; i < 64; i++) {
            var entry = sessions.open("-", Object::new);
            assertNotEquals(first.token(), entry.token());
            assertNotSame(first.state(), entry.state());
        }
        assertNull(sessions.open("-", Object::new));
        assertSame(first, sessions.open(first.token(), Object::new));
    }
}
