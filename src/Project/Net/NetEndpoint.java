package Project.Net;

public record NetEndpoint(String host, int port) {
    public NetEndpoint {
        if (host == null || host.isBlank() || host.chars().anyMatch(Character::isWhitespace))
            throw new IllegalArgumentException("Enter a host name or IP address.");
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Port must be between 1 and 65535.");
    }

    public static NetEndpoint parse(String value, int defaultPort) {
        if (defaultPort < 1 || defaultPort > 65535) throw new IllegalArgumentException("Invalid default port.");
        String input = value == null ? "" : value.trim();
        if (input.isEmpty()) throw new IllegalArgumentException("Enter a host name or IP address.");

        String host;
        int port = defaultPort;
        if (input.startsWith("[")) {
            int closing = input.indexOf(']');
            if (closing < 0) throw new IllegalArgumentException("IPv6 addresses must be enclosed in brackets.");
            host = input.substring(1, closing);
            String suffix = input.substring(closing + 1);
            if (!suffix.isEmpty()) {
                if (!suffix.startsWith(":")) throw new IllegalArgumentException("Expected :port after the address.");
                port = parsePort(suffix.substring(1));
            }
        } else {
            int firstColon = input.indexOf(':');
            int lastColon = input.lastIndexOf(':');
            if (firstColon >= 0 && firstColon == lastColon) {
                host = input.substring(0, firstColon);
                port = parsePort(input.substring(firstColon + 1));
            } else {
                host = input;
            }
        }
        return new NetEndpoint(host, port);
    }

    private static int parsePort(String value) {
        if (value.isEmpty()) throw new IllegalArgumentException("Port is missing.");
        try {
            int port = Integer.parseInt(value);
            if (port < 1 || port > 65535) throw new IllegalArgumentException("Port must be between 1 and 65535.");
            return port;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Port must be a number between 1 and 65535.", exception);
        }
    }
}