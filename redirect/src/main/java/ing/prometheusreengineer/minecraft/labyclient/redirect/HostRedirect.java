package ing.prometheusreengineer.minecraft.labyclient.redirect;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.net.spi.InetAddressResolverProvider;
import java.util.stream.Stream;

/**
 * Sends the game to the replay: LabyMod's address for LabyConnect is fixed in its code, so with this jar on the game's
 * class path, Java itself finds that one host on loopback. Every other host resolves as usual.
 */
public final class HostRedirect extends InetAddressResolverProvider {
    static final String HOST = "play.laby.net";

    @Override
    public InetAddressResolver get(Configuration configuration) {
        InetAddressResolver system = configuration.builtinResolver();
        return new InetAddressResolver() {
            @Override
            public Stream<InetAddress> lookupByName(String host, LookupPolicy policy) throws UnknownHostException {
                if (HOST.equalsIgnoreCase(host)) {
                    return Stream.of(InetAddress.getByAddress(host, new byte[] {127, 0, 0, 1}));
                }
                return system.lookupByName(host, policy);
            }

            @Override
            public String lookupByAddress(byte[] address) throws UnknownHostException {
                return system.lookupByAddress(address);
            }
        };
    }

    @Override
    public String name() {
        return "labyclient-redirect";
    }
}
