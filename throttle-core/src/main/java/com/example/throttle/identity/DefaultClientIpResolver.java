package com.example.throttle.identity;

import com.example.throttle.model.ThrottleRequest;
import com.example.throttle.spi.ClientIpResolver;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Resolve o IP do cliente respeitando proxies confiáveis.
 *
 * <p>Sem proxies confiáveis configurados, usa o endereço da conexão e ignora {@code X-Forwarded-For}
 * (que o cliente pode forjar). Com proxies confiáveis (IP ou CIDR), percorre o header da direita para a
 * esquerda e devolve o primeiro endereço que não seja um proxy confiável.
 */
public final class DefaultClientIpResolver implements ClientIpResolver {

    private static final Pattern LITERAL_IP = Pattern.compile("[0-9a-fA-F:.]+");

    private record Cidr(byte[] network, int prefixBits) {
        boolean contains(byte[] addr) {
            if (addr.length != network.length) {
                return false;
            }
            int full = prefixBits / 8;
            for (int i = 0; i < full; i++) {
                if (addr[i] != network[i]) {
                    return false;
                }
            }
            int rest = prefixBits % 8;
            if (rest == 0) {
                return true;
            }
            int mask = 0xFF << (8 - rest);
            return (addr[full] & mask) == (network[full] & mask);
        }
    }

    private final String headerName;
    private final List<Cidr> trusted = new ArrayList<>();

    public DefaultClientIpResolver(String headerName, List<String> trustedProxies) {
        this.headerName = headerName;
        for (String entry : trustedProxies) {
            trusted.add(parseCidr(entry.trim()));
        }
    }

    @Override
    public String resolve(ThrottleRequest request) {
        String remote = clean(request.remoteAddress());
        if (remote == null || trusted.isEmpty() || !isTrusted(remote)) {
            return remote;
        }
        List<String> forwarded = new ArrayList<>();
        for (String line : request.header(headerName)) {
            for (String part : line.split(",")) {
                String ip = clean(part);
                if (ip != null) {
                    forwarded.add(ip);
                }
            }
        }
        for (int i = forwarded.size() - 1; i >= 0; i--) {
            if (!isTrusted(forwarded.get(i))) {
                return forwarded.get(i);
            }
        }
        return forwarded.isEmpty() ? remote : forwarded.get(0);
    }

    private boolean isTrusted(String ip) {
        byte[] addr = bytes(ip);
        if (addr == null) {
            return false;
        }
        for (Cidr c : trusted) {
            if (c.contains(addr)) {
                return true;
            }
        }
        return false;
    }

    private static Cidr parseCidr(String entry) {
        String ip = entry;
        Integer bits = null;
        int slash = entry.indexOf('/');
        if (slash >= 0) {
            ip = entry.substring(0, slash);
            bits = Integer.parseInt(entry.substring(slash + 1));
        }
        byte[] addr = bytes(ip);
        if (addr == null) {
            throw new IllegalArgumentException("Proxy confiável inválido: '" + entry + "'");
        }
        int max = addr.length * 8;
        int prefix = bits == null ? max : bits;
        if (prefix < 0 || prefix > max) {
            throw new IllegalArgumentException("Prefixo inválido em '" + entry + "'");
        }
        return new Cidr(addr, prefix);
    }

    /** Só aceita IP literal, para nunca disparar consulta de DNS. */
    private static byte[] bytes(String ip) {
        if (ip == null || !LITERAL_IP.matcher(ip).matches()) {
            return null;
        }
        try {
            return InetAddress.getByName(ip).getAddress();
        } catch (UnknownHostException e) {
            return null;
        }
    }

    private static String clean(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.startsWith("[") && s.contains("]")) { // [::1]:8080
            s = s.substring(1, s.indexOf(']'));
        } else if (s.indexOf(':') >= 0 && s.indexOf(':') == s.lastIndexOf(':') && s.contains(".")) { // 1.2.3.4:8080
            s = s.substring(0, s.indexOf(':'));
        }
        int zone = s.indexOf('%');
        if (zone >= 0) {
            s = s.substring(0, zone);
        }
        return s.isEmpty() ? null : s;
    }
}
