package gratis;

import java.io.*;
import java.net.*;
import java.util.HashSet;
import static java.nio.charset.StandardCharsets.US_ASCII;

/** Serialized by Demo. One bounded snapshot per command, with no KEYS or arbitrary RESP. */
final class Playground {
    private static final Sessions<HashSet<String>> sessions = new Sessions<>();

    static String run(String body) throws IOException {
        String[] parts = body.split(" ", 2);
        if (parts.length != 2 || !parts[1].matches(
                "(?:SET [a-zA-Z0-9_-]{1,24} [a-zA-Z0-9._-]{1,64}|(?:GET|INCR|TTL|DEL) [a-zA-Z0-9_-]{1,24}|EXPIRE [a-zA-Z0-9_-]{1,24} (?:[1-9][0-9]?|1[01][0-9]|120))"))
            throw new IllegalArgumentException();
        var session = sessions.open(parts[0], HashSet::new);
        if (session == null) throw new IllegalStateException();
        String[] args = parts[1].split(" ");
        var keys = session.state();
        String name = args[1];
        if (!keys.contains(name) && keys.size() >= 12) throw new IllegalArgumentException();
        String prefix = session.token() + ":";
        String key = prefix + name;
        long remaining = Math.max(1, session.end() - System.currentTimeMillis());
        String command = switch (args[0]) {
            case "SET" -> "SET " + key + " " + args[2] + " PX " + remaining;
            case "EXPIRE" -> "PEXPIRE " + key + " " + Math.min(remaining, Integer.parseInt(args[2]) * 1000L);
            default -> args[0] + " " + key;
        };
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", 6379), 500);
            socket.setSoTimeout(1000);
            socket.setTcpNoDelay(true);
            var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), US_ASCII));
            var out = socket.getOutputStream();
            // INCR preserves expiry, but a missing key would otherwise live indefinitely.
            if (args[0].equals("INCR")) call(out, in, "SET " + key + " 0 NX PX " + remaining);
            String answer = call(out, in, command);
            if (args[0].equals("INCR") && call(out, in, "PTTL " + key).equals(":-1"))
                call(out, in, "PEXPIRE " + key + " " + remaining);
            keys.add(name);
            var result = new StringBuilder(session.token()).append('\n').append(answer);
            var iterator = keys.iterator();
            while (iterator.hasNext()) {
                String item = iterator.next();
                String full = prefix + item;
                String value = call(out, in, "GET " + full);
                String ttl = call(out, in, "PTTL " + full);
                if (value.equals("$-1") || ttl.equals(":-2")) iterator.remove();
                else result.append('\n').append(item).append(' ').append(value).append(' ')
                        .append(ttl.substring(1)).append(' ').append(Slots.slot(full.getBytes(US_ASCII)));
            }
            return result.toString();
        }
    }

    private static String call(OutputStream out, BufferedReader in, String cmd) throws IOException {
        out.write((cmd + "\r\n").getBytes(US_ASCII));
        String reply = in.readLine();
        if (reply == null) throw new EOFException();
        if (reply.startsWith("$") && !reply.equals("$-1")) {
            reply = in.readLine();
            if (reply == null) throw new EOFException();
        }
        return reply;
    }
}
