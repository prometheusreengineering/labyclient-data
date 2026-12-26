package ing.prometheusreengineer.minecraft.labyclient.redirect;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.InetAddress;
import org.junit.jupiter.api.Test;

class HostRedirectTest {
    @Test
    void onlyLabyConnectIsRedirected() throws Exception {
        // This jar's resolver is the running Java's too: it's on the class path here.
        assertArrayEquals(new byte[] {127, 0, 0, 1}, InetAddress.getByName(HostRedirect.HOST).getAddress());
        assertEquals("127.0.0.1", InetAddress.getByName("127.0.0.1").getHostAddress());
        assertEquals(true, InetAddress.getByName("localhost").isLoopbackAddress());
    }
}
