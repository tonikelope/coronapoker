/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Serves one fixed log snapshot on a temporary, private LAN URL. */
final class GdxDebugShareServer implements AutoCloseable {

    enum LogKind {
        DEBUG("gdx.debug_share.web.title"),
        GAME("gdx.settings.game.session.action.game_log");

        private final String titleKey;

        LogKind(String titleKey) {
            this.titleKey = titleKey;
        }

        String title(GdxGameText text) {
            return text.translate(titleKey);
        }
    }

    static final Duration LIFETIME = Duration.ofMinutes(2);
    private static final int REQUEST_LIMIT = 16 * 1024;
    private static final int REQUEST_TIMEOUT_MS = 3_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-z_]+)}}");
    private static final ScheduledThreadPoolExecutor EXPIRY = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "CoronaPoker-debug-share-expiry");
        thread.setDaemon(true);
        return thread;
    });

    static {
        EXPIRY.setRemoveOnCancelPolicy(true);
    }

    private final ServerSocket server;
    private final URI address;
    private final long deadline;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicReference<Socket> peer = new AtomicReference<>();
    private final ScheduledFuture<?> expiry;

    static InetAddress localAddress() throws IOException {
        var addresses = new ArrayList<String>();
        addresses.add(GdxLocalServerAddresses.LOOPBACK_NAME);
        for (String candidate : GdxLocalServerAddresses.discover()) {
            if (!GdxLocalServerAddresses.LOOPBACK_NAME.equals(candidate)
                    && InetAddress.getByName(candidate).isSiteLocalAddress()) {
                addresses.add(candidate);
            }
        }
        String preferred = GdxLocalServerAddresses.preferredAddress(addresses);
        return GdxLocalServerAddresses.LOOPBACK_NAME.equals(preferred)
                ? null : InetAddress.getByName(preferred);
    }

    GdxDebugShareServer(InetAddress bindAddress, String snapshot, GdxGameText text,
            Duration lifetime, LogKind kind) throws IOException {
        String path = "/" + token();
        String nonce = token();
        byte[] page = page(snapshot, text, nonce, kind);
        server = new ServerSocket();
        try {
            server.bind(new InetSocketAddress(bindAddress, 0), 4);
        } catch (IOException | RuntimeException failure) {
            closeSocket(server);
            throw failure;
        }
        address = URI.create("http://" + bindAddress.getHostAddress()
                + ":" + server.getLocalPort() + path);
        deadline = System.nanoTime() + lifetime.toNanos();
        expiry = EXPIRY.schedule(this::stop, lifetime.toNanos(), TimeUnit.NANOSECONDS);
        Thread listener = new Thread(() -> listen(page, nonce), "CoronaPoker-debug-share");
        listener.setDaemon(true);
        listener.start();
    }

    URI address() {
        return address;
    }

    BitMatrix qrCode() throws WriterException {
        return new QRCodeWriter().encode(address.toASCIIString(), BarcodeFormat.QR_CODE, 0, 0);
    }

    long remainingSeconds() {
        return Math.max(0, (deadline - System.nanoTime() + 999_999_999L) / 1_000_000_000L);
    }

    private void listen(byte[] page, String nonce) {
        try {
            while (!closed.get()) {
                try (Socket socket = server.accept()) {
                    peer.set(socket);
                    try {
                        if (closed.get()) return;
                        socket.setSoTimeout(REQUEST_TIMEOUT_MS);
                        serve(socket, page, nonce);
                    } catch (IOException disconnected) {
                        // A request interrupted by its client does not end the session.
                    } finally {
                        peer.compareAndSet(socket, null);
                    }
                }
            }
        } catch (IOException stopped) {
            close();
        }
    }

    private void serve(Socket socket, byte[] page, String nonce) throws IOException {
        String[] headers = requestHeaders(socket).split("\r\n");
        String[] request = headers[0].split(" ");
        String host = null;
        for (int i = 1; i < headers.length; i++) {
            if (headers[i].regionMatches(true, 0, "Host:", 0, 5)) {
                if (host != null) return;
                host = headers[i].substring(5).strip();
            }
        }
        String common = "Connection: close\r\nCache-Control: no-store\r\n";
        var output = socket.getOutputStream();
        if (closed.get() || System.nanoTime() >= deadline || request.length != 3
                || !address.getRawPath().equals(request[1]) || !address.getRawAuthority().equals(host)) {
            output.write(("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n" + common + "\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            return;
        }
        boolean head = "HEAD".equals(request[0]);
        if (!head && !"GET".equals(request[0])) {
            output.write(("HTTP/1.1 405 Method Not Allowed\r\nAllow: GET, HEAD\r\nContent-Length: 0\r\n"
                    + common + "\r\n").getBytes(StandardCharsets.US_ASCII));
            return;
        }
        output.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: "
                + page.length + "\r\n" + common
                + "Referrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n"
                + "Content-Security-Policy: default-src 'none'; img-src data:; script-src 'nonce-"
                + nonce + "'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; "
                + "frame-ancestors 'none'\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        if (!head) output.write(page);
    }

    private static String requestHeaders(Socket socket) throws IOException {
        var input = new BufferedInputStream(socket.getInputStream());
        byte[] bytes = new byte[REQUEST_LIMIT];
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(REQUEST_TIMEOUT_MS);
        int tail = 0;
        for (int i = 0; i < bytes.length && System.nanoTime() < end; i++) {
            int value = input.read();
            if (value < 0) break;
            bytes[i] = (byte) value;
            tail = (tail << 8) | value;
            if (tail == 0x0d0a0d0a) return new String(bytes, 0, i - 3, StandardCharsets.US_ASCII);
        }
        throw new IOException("Incomplete debug share HTTP headers");
    }

    private static byte[] page(String snapshot, GdxGameText text, String nonce, LogKind kind) throws IOException {
        var values = new HashMap<>(text.messagesWithPrefix("gdx.debug_share.web."));
        values.put("title", kind.title(text));
        values.put("lang", text.language());
        values.put("snapshot", snapshot);
        values.put("nonce", nonce);
        values.put("logo", Base64.getEncoder().encodeToString(Assets.LOGO));
        return PLACEHOLDER.matcher(Assets.TEMPLATE)
                .replaceAll(match -> Matcher.quoteReplacement(escape(values.get(match.group(1)))))
                .getBytes(StandardCharsets.UTF_8);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static byte[] resource(String name) throws IOException {
        try (var input = GdxDebugShareServer.class.getResourceAsStream(name)) {
            if (input == null) throw new IOException("Missing debug share resource: " + name);
            return input.readAllBytes();
        }
    }

    private static String token() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    @Override
    public void close() {
        expiry.cancel(false);
        stop();
    }

    private void stop() {
        if (closed.compareAndSet(false, true)) {
            closeSocket(server);
            closeSocket(peer.getAndSet(null));
        }
    }

    private static void closeSocket(Closeable socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException alreadyClosed) {
            // The session has already been invalidated.
        }
    }

    private static final class Assets {
        static final byte[] LOGO;
        static final String TEMPLATE;

        static {
            try {
                LOGO = resource("/images/corona_poker_16.png");
                TEMPLATE = new String(resource("/debug-share/index.html"), StandardCharsets.UTF_8);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }
}
