/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.tonikelope.coronapoker.DebugLog;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.logging.Level;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class GdxDebugShareServerTest {

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void scannedCodeServesOnlyItsSnapshotAndClosingRevokesIt() throws Exception {
        String snapshot = "INFO: & <jugador> </textarea> \uD83C\uDCCF {{title}}";
        URI scanned;
        try (var session = session(snapshot, Duration.ofMinutes(2))) {
            scanned = scan(session);
            assertEquals(session.address(), scanned);
            assertEquals(404, request(scanned.resolve("/"), "GET").statusCode());
            assertEquals(405, request(scanned, "POST").statusCode());
            var response = request(scanned, "GET");
            assertEquals(200, response.statusCode());
            assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
            assertTrue(response.headers().firstValue("Content-Security-Policy").orElseThrow().contains("script-src 'nonce-"));
            assertTrue(response.body().contains("<html lang=\"es\">"));
            assertTrue(response.body().contains("alt=\"CoronaPoker\""));
            assertTrue(response.body().contains("Copiar registro"));
            assertTrue(response.body().contains("&amp; &lt;jugador&gt; &lt;/textarea&gt; \uD83C\uDCCF {{title}}"));
            assertFalse(response.body().contains("</textarea> \uD83C\uDCCF"));
            assertEquals("", request(scanned, "HEAD").body());
        }
        assertThrows(IOException.class, () -> request(scanned, "GET"));
        try (var retry = session(snapshot, Duration.ofMinutes(2))) {
            assertNotEquals(scanned.getPath(), retry.address().getPath());
        }
    }

    @Test
    void expiryRevokesTheUrlWithoutAUiFrame() throws Exception {
        try (var session = session("example", Duration.ofMillis(500))) {
            assertEquals(200, request(session.address(), "GET").statusCode());
            Thread.sleep(800);
            assertEquals(0, session.remainingSeconds());
            assertThrows(IOException.class, () -> request(session.address(), "GET"));
        }
    }

    @Test
    void gameSharePageUsesTheGameLogTitleAndPayload() throws Exception {
        String gameLog = "MANO 1\n(D ) Ana -> [A♠] [K♣]\nRESULTADO: ANA GANA 20";
        try (var session = new GdxDebugShareServer(InetAddress.getByName("127.0.0.1"), gameLog,
                new GdxGameText("es"), Duration.ofMinutes(2), GdxDebugShareServer.LogKind.GAME)) {
            var response = request(scan(session), "GET");
            assertEquals(200, response.statusCode());
            assertTrue(response.body().contains("<h1>Registro de la timba</h1>"));
            assertTrue(response.body().contains(gameLog.replace(">", "&gt;")));
            assertFalse(response.body().contains("<h1>Registro de depuración</h1>"));
        }
    }

    @Test
    void machineInformationSurvivesLogRollover() {
        DebugLog.clear();
        try {
            GdxSystemDiagnostics.record();
            for (int i = 0; i < 128; i++) {
                DebugLog.appendConsoleLine("test", Level.INFO, "diagnostic entry " + i + " " + "x".repeat(8192));
            }
            String snapshot = DebugLog.snapshot();
            for (String label : new String[]{"Operating system:", "Java:", "GPU (OpenGL renderer):", "CPU:", "System RAM:"}) {
                assertTrue(snapshot.contains(label), label);
            }
            assertFalse(snapshot.contains("diagnostic entry 0 "));
            assertTrue(snapshot.contains("diagnostic entry 127 "));
        } finally {
            DebugLog.clear();
        }
    }

    private static GdxDebugShareServer session(String snapshot, Duration lifetime) throws IOException {
        return new GdxDebugShareServer(InetAddress.getByName("127.0.0.1"), snapshot,
                new GdxGameText("es"), lifetime, GdxDebugShareServer.LogKind.DEBUG);
    }

    private HttpResponse<String> request(URI url, String method) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(3))
                .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static URI scan(GdxDebugShareServer session) throws Exception {
        var code = session.qrCode();
        int side = code.getWidth() * 4;
        int[] pixels = new int[side * side];
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                pixels[y * side + x] = code.get(x / 4, y / 4) ? 0x000000 : 0xffffff;
            }
        }
        var image = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(side, side, pixels)));
        return URI.create(new QRCodeReader().decode(image, Map.of(DecodeHintType.PURE_BARCODE, true)).getText());
    }
}
