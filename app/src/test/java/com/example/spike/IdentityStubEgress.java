package com.example.spike;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Set;

import com.example.spike.kernel.net.AddressScope;
import com.example.spike.web.api.EgressGuard;

/**
 * Egress guard for identity tests whose IdP/directory transport is
 * a fake seam (no sockets): DNS is scripted so the exact stub
 * hosts resolve to a public address, and those hosts are the
 * operator allowlist (the on-prem exemption, e.g. http fake IdP).
 * Any other host does not resolve, so the P0 guard still blocks
 * it before the transport or any secret is touched — production
 * egress policy is unchanged, only the test fixture declares its
 * stub hosts explicitly.
 */
final class IdentityStubEgress {

    private IdentityStubEgress() {
    }

    static EgressGuard guard(String... stubHosts) {
        Set<String> hosts = Set.of(stubHosts);
        InetAddress publicAddress = publicAddress();
        return new EgressGuard(host -> {
            if (!hosts.contains(host)) {
                throw new UnknownHostException(host);
            }
            return List.of(publicAddress);
        }, List.of(), List.copyOf(hosts), true);
    }

    private static InetAddress publicAddress() {
        try {
            return InetAddress.getByAddress(AddressScope
                    .parseLiteral("93.184.216.34").orElseThrow());
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
