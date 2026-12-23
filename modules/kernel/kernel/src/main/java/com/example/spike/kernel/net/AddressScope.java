package com.example.spike.kernel.net;

import java.net.InetAddress;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Pure address vocabulary for egress (SSRF) policy: classifies an IP
 * address or IP literal into a scope using explicit CIDR tables.
 *
 * <p>No policy and no I/O: this class never resolves DNS. Callers
 * (web egress guard, modeling transport, secret-store and Quickwit
 * transports) decide what each scope means for their trust class.
 * The CIDR tables are deliberately explicit instead of relying on
 * {@link InetAddress} predicates, which do not cover IPv6 ULA
 * ({@code fc00::/7}), CGNAT ({@code 100.64.0.0/10}), benchmarking
 * ({@code 198.18.0.0/15}) or the documentation ranges.
 *
 * <p>Literal parsing covers the forms URL parsers and resolvers
 * historically accept, so a guard cannot be bypassed by spelling:
 * dotted decimal, {@code inet_aton} short forms ({@code 127.1},
 * {@code 127.0.1}), a single 32-bit number, and per-part
 * decimal/octal/hex ({@code 0177.0.0.1}, {@code 0x7f.0.0.1},
 * {@code 0x7f000001}, {@code 2130706433}), plus IPv6 literals with
 * {@code ::} compression and an embedded dotted-quad tail.
 * IPv4-mapped ({@code ::ffff:a.b.c.d}), IPv4-compatible, NAT64
 * ({@code 64:ff9b::/96}) and 6to4 ({@code 2002::/16}) addresses are
 * classified by their embedded IPv4 address; a translation prefix
 * embedding a public address is {@link Scope#RESERVED}, never
 * {@link Scope#PUBLIC}, because the egress path is a translator,
 * not the public host itself.
 */
public final class AddressScope {

    public enum Scope {
        PUBLIC,
        PRIVATE,
        LOOPBACK,
        LINK_LOCAL,
        METADATA,
        MULTICAST,
        RESERVED,
        UNSPECIFIED;

        public boolean isPublic() {
            return this == PUBLIC;
        }

        /** Metadata and link-local: never reachable, allowlist or not. */
        public boolean isAlwaysBlocked() {
            return this == METADATA || this == LINK_LOCAL;
        }
    }

    /** Well-known cloud metadata hostnames (blocked by name, pre-DNS). */
    private static final Set<String> METADATA_HOSTNAMES = Set.of(
            "metadata.google.internal",
            "metadata.google",
            "instance-data");

    private AddressScope() {
    }

    public static Scope classify(InetAddress address) {
        return address == null ? Scope.UNSPECIFIED
                : classify(address.getAddress());
    }

    /** Classify a raw 4- or 16-byte address; anything else is reserved. */
    public static Scope classify(byte[] address) {
        if (address == null) {
            return Scope.UNSPECIFIED;
        }
        if (address.length == 4) {
            return classifyV4(u32(address, 0));
        }
        if (address.length == 16) {
            return classifyV6(address);
        }
        return Scope.RESERVED;
    }

    private static Scope classifyV4(long ip) {
        if (ip == 0L) {
            return Scope.UNSPECIFIED; // 0.0.0.0
        }
        if (in(ip, 0x00000000L, 8)) {
            return Scope.RESERVED; // 0.0.0.0/8 "this network"
        }
        if (in(ip, 0x0A000000L, 8) || in(ip, 0xAC100000L, 12)
                || in(ip, 0xC0A80000L, 16)) {
            return Scope.PRIVATE; // 10/8, 172.16/12, 192.168/16
        }
        if (in(ip, 0x64400000L, 10)) {
            return Scope.PRIVATE; // 100.64/10 CGNAT shared address space
        }
        if (in(ip, 0x7F000000L, 8)) {
            return Scope.LOOPBACK; // 127/8
        }
        if (ip == 0xA9FEA9FEL) {
            return Scope.METADATA; // 169.254.169.254 cloud metadata
        }
        if (in(ip, 0xA9FE0000L, 16)) {
            return Scope.LINK_LOCAL; // 169.254/16
        }
        if (in(ip, 0xE0000000L, 4)) {
            return Scope.MULTICAST; // 224/4
        }
        if (in(ip, 0xC0000000L, 24) // 192.0.0/24 IETF special registry
                || in(ip, 0xC0000200L, 24) // 192.0.2/24 TEST-NET-1
                || in(ip, 0xC0586300L, 24) // 192.88.99/24 6to4 relay (deprecated)
                || in(ip, 0xC6120000L, 15) // 198.18/15 benchmarking
                || in(ip, 0xC6336400L, 24) // 198.51.100/24 TEST-NET-2
                || in(ip, 0xCB007100L, 24) // 203.0.113/24 TEST-NET-3
                || in(ip, 0xF0000000L, 4)) { // 240/4 incl. 255.255.255.255
            return Scope.RESERVED;
        }
        return Scope.PUBLIC;
    }

    private static Scope classifyV6(byte[] a) {
        long hi = u64(a, 0);
        long lo = u64(a, 8);
        if (hi == 0L && lo == 0L) {
            return Scope.UNSPECIFIED; // ::
        }
        if (hi == 0L && lo == 1L) {
            return Scope.LOOPBACK; // ::1
        }
        // IPv4-mapped ::ffff:a.b.c.d and IPv4-compatible ::a.b.c.d:
        // classify by the embedded address (covers ::ffff:127.0.0.1
        // and ::ffff:169.254.169.254 spellings).
        if (hi == 0L && (lo >>> 32) == 0xFFFFL) {
            return classifyV4(lo & 0xFFFFFFFFL);
        }
        if (hi == 0L && (lo >>> 32) == 0L) {
            return classifyV4(lo & 0xFFFFFFFFL);
        }
        // NAT64 well-known 64:ff9b::/96 and local-use 64:ff9b:1::/48,
        // 6to4 2002::/16: embedded IPv4 decides; public embedded is
        // still only a translator, so RESERVED rather than PUBLIC.
        if ((hi >>> 32) == 0x0064FF9BL && (hi & 0xFFFFFFFFL) == 0L) {
            return embedded(lo & 0xFFFFFFFFL);
        }
        if ((hi >>> 16) == 0x0064FF9B0001L) {
            // RFC 6052 /48 embedding: v4 high half at bits 48-63,
            // zero "u" octet at 64-71, v4 low half at bits 72-87.
            Scope embedded = embedded(((hi & 0xFFFFL) << 16)
                    | ((lo >>> 40) & 0xFFFFL));
            return embedded == Scope.RESERVED ? Scope.PRIVATE : embedded;
        }
        if ((hi >>> 48) == 0x2002L) {
            return embedded((hi >>> 16) & 0xFFFFFFFFL);
        }
        if (hi == 0xFD000EC200000000L && lo == 0x254L) {
            return Scope.METADATA; // fd00:ec2::254 (AWS IPv6 metadata)
        }
        int first16 = (int) (hi >>> 48);
        if ((first16 & 0xFE00) == 0xFC00) {
            return Scope.PRIVATE; // fc00::/7 unique local
        }
        if ((first16 & 0xFFC0) == 0xFE80) {
            return Scope.LINK_LOCAL; // fe80::/10
        }
        if ((first16 & 0xFFC0) == 0xFEC0) {
            return Scope.PRIVATE; // fec0::/10 site-local (deprecated)
        }
        if ((first16 & 0xFF00) == 0xFF00) {
            return Scope.MULTICAST; // ff00::/8
        }
        if ((hi >>> 32) == 0x01000000L && (hi & 0xFFFFFFFFL) == 0L) {
            return Scope.RESERVED; // 100::/64 discard-only
        }
        if ((hi >>> 32) == 0x20010DB8L) {
            return Scope.RESERVED; // 2001:db8::/32 documentation
        }
        return Scope.PUBLIC;
    }

    private static Scope embedded(long ipv4) {
        Scope scope = classifyV4(ipv4);
        return scope == Scope.PUBLIC ? Scope.RESERVED : scope;
    }

    private static boolean in(long ip, long network, int prefixBits) {
        long mask = prefixBits == 0 ? 0L
                : (0xFFFFFFFFL << (32 - prefixBits)) & 0xFFFFFFFFL;
        return (ip & mask) == (network & mask);
    }

    private static long u32(byte[] a, int offset) {
        return ((a[offset] & 0xFFL) << 24)
                | ((a[offset + 1] & 0xFFL) << 16)
                | ((a[offset + 2] & 0xFFL) << 8)
                | (a[offset + 3] & 0xFFL);
    }

    private static long u64(byte[] a, int offset) {
        long value = 0L;
        for (int i = 0; i < 8; i++) {
            value = (value << 8) | (a[offset + i] & 0xFFL);
        }
        return value;
    }

    /**
     * True for hostnames that name a cloud metadata service. The
     * caller passes an already lower-cased, trailing-dot-stripped
     * host. {@code localhost} / {@code *.localhost} are loopback by
     * name and reported by {@link #isLoopbackHostname(String)}.
     */
    public static boolean isMetadataHostname(String normalizedHost) {
        return normalizedHost != null
                && METADATA_HOSTNAMES.contains(normalizedHost);
    }

    public static boolean isLoopbackHostname(String normalizedHost) {
        return normalizedHost != null
                && (normalizedHost.equals("localhost")
                        || normalizedHost.endsWith(".localhost"));
    }

    /**
     * Parse an IP literal host (no brackets, no trailing dot, no
     * zone id) into raw bytes. Empty when the host is a DNS name.
     * A malformed numeric-looking host also yields empty; callers
     * must treat {@link #isNumericLiteralCandidate(String)} hosts
     * that do not parse as invalid instead of falling back to DNS,
     * because resolvers disagree on those spellings.
     */
    public static Optional<byte[]> parseLiteral(String host) {
        if (host == null || host.isEmpty()) {
            return Optional.empty();
        }
        if (host.indexOf(':') >= 0) {
            return Optional.ofNullable(parseV6(host));
        }
        return Optional.ofNullable(parseV4Numeric(host));
    }

    /**
     * True when every dot-separated label is a decimal/octal/hex
     * number, i.e. the host is meant as an IPv4 literal in some
     * spelling ({@code 2130706433}, {@code 0x7f.1}, {@code 1.2.3.4.5}).
     * Such a host must never be handed to DNS as a name.
     */
    public static boolean isNumericLiteralCandidate(String host) {
        if (host == null || host.isEmpty() || host.indexOf(':') >= 0) {
            return false;
        }
        for (String label : host.split("\\.", -1)) {
            if (parseNumericPart(label) == null) {
                return false;
            }
        }
        return true;
    }

    /** inet_aton semantics: 1-4 numeric parts, last part fills the rest. */
    private static byte[] parseV4Numeric(String host) {
        String[] labels = host.split("\\.", -1);
        if (labels.length > 4) {
            return null;
        }
        long[] parts = new long[labels.length];
        for (int i = 0; i < labels.length; i++) {
            Long part = parseNumericPart(labels[i]);
            if (part == null) {
                return null;
            }
            parts[i] = part;
        }
        int last = parts.length - 1;
        for (int i = 0; i < last; i++) {
            if (parts[i] > 0xFFL) {
                return null;
            }
        }
        long lastMax = switch (parts.length) {
            case 1 -> 0xFFFFFFFFL;
            case 2 -> 0xFFFFFFL;
            case 3 -> 0xFFFFL;
            default -> 0xFFL;
        };
        if (parts[last] > lastMax) {
            return null;
        }
        long ip = parts[last];
        for (int i = 0; i < last; i++) {
            ip |= parts[i] << (24 - 8 * i);
        }
        return new byte[] {
                (byte) (ip >>> 24), (byte) (ip >>> 16),
                (byte) (ip >>> 8), (byte) ip };
    }

    /** One inet_aton part: 0x hex, leading-0 octal, else decimal. */
    private static Long parseNumericPart(String label) {
        if (label == null || label.isEmpty() || label.length() > 18) {
            return null;
        }
        String lower = label.toLowerCase(Locale.ROOT);
        int radix = 10;
        String digits = lower;
        if (lower.startsWith("0x")) {
            radix = 16;
            digits = lower.substring(2);
            if (digits.isEmpty()) {
                return null;
            }
        } else if (lower.length() > 1 && lower.startsWith("0")) {
            radix = 8;
            digits = lower.substring(1);
        }
        for (int i = 0; i < digits.length(); i++) {
            if (Character.digit(digits.charAt(i), radix) < 0) {
                return null;
            }
        }
        try {
            long value = Long.parseLong(digits, radix);
            return value <= 0xFFFFFFFFL ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** IPv6 literal: hex groups, one {@code ::}, optional v4 tail. */
    private static byte[] parseV6(String host) {
        String text = host.toLowerCase(Locale.ROOT);
        int zone = text.indexOf('%');
        if (zone >= 0) {
            // Zone ids only make sense on link-local; strip so the
            // address still classifies (and is then blocked).
            text = text.substring(0, zone);
        }
        int doubleColon = text.indexOf("::");
        if (doubleColon >= 0
                && text.indexOf("::", doubleColon + 2) >= 0) {
            return null;
        }
        String head = doubleColon >= 0 ? text.substring(0, doubleColon)
                : text;
        String tail = doubleColon >= 0 ? text.substring(doubleColon + 2)
                : null;
        int[] headGroups = parseV6Groups(head, tail == null);
        if (headGroups == null) {
            return null;
        }
        int[] tailGroups = tail == null ? new int[0]
                : parseV6Groups(tail, true);
        if (tailGroups == null) {
            return null;
        }
        int total = headGroups.length + tailGroups.length;
        if (doubleColon < 0 && total != 8) {
            return null;
        }
        if (doubleColon >= 0 && total > 7) {
            return null;
        }
        byte[] out = new byte[16];
        int pos = 0;
        for (int group : headGroups) {
            out[pos++] = (byte) (group >>> 8);
            out[pos++] = (byte) group;
        }
        pos += (8 - total) * 2;
        for (int group : tailGroups) {
            out[pos++] = (byte) (group >>> 8);
            out[pos++] = (byte) group;
        }
        return out;
    }

    private static int[] parseV6Groups(String text, boolean allowV4Tail) {
        if (text.isEmpty()) {
            return new int[0];
        }
        String[] labels = text.split(":", -1);
        int[] groups = new int[labels.length + 1];
        int count = 0;
        for (int i = 0; i < labels.length; i++) {
            String label = labels[i];
            if (label.indexOf('.') >= 0) {
                if (!allowV4Tail || i != labels.length - 1) {
                    return null;
                }
                byte[] v4 = parseV4Numeric(label);
                // Embedded tail must be a plain dotted quad.
                if (v4 == null || label.split("\\.", -1).length != 4) {
                    return null;
                }
                groups[count++] = ((v4[0] & 0xFF) << 8) | (v4[1] & 0xFF);
                groups[count++] = ((v4[2] & 0xFF) << 8) | (v4[3] & 0xFF);
            } else {
                if (label.isEmpty() || label.length() > 4) {
                    return null;
                }
                for (int j = 0; j < label.length(); j++) {
                    if (Character.digit(label.charAt(j), 16) < 0) {
                        return null;
                    }
                }
                groups[count++] = Integer.parseInt(label, 16);
            }
        }
        int[] result = new int[count];
        System.arraycopy(groups, 0, result, 0, count);
        return result;
    }
}
