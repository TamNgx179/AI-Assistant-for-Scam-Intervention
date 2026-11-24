package com.scamintervention.platform.common.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import com.jayway.jsonpath.JsonPath;
import com.scamintervention.platform.common.mail.MailSender.MailSendException;
import com.scamintervention.platform.common.mail.MailSender.OutgoingMail;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * P4c AC-5 / EC-13: the Brevo adapter against an in-process HTTP server standing in for
 * api.brevo.com (an external boundary the tests do not own).
 */
class BrevoMailSenderTest {

    private static final String KEY = "test-only-brevo-key";

    private HttpServer server;
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> method = new AtomicReference<>();
    private final AtomicReference<String> apiKey = new AtomicReference<>();
    private final AtomicReference<String> contentType = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void postsTheMessageToSmtpEmailWithTheApiKeyHeader() throws IOException {
        String baseUrl = start(201, 0);
        BrevoMailSender sender = new BrevoMailSender(baseUrl + "/", KEY, "sender@example.com", "Fraud Detection");

        sender.send(new OutgoingMail("minh@example.com", "Mã \"OTP\"", "Mã: 123456\nDòng 2", "<p>Mã: <b>123456</b></p>"));

        assertThat(method.get()).isEqualTo("POST");
        assertThat(path.get()).isEqualTo("/v3/smtp/email");
        assertThat(apiKey.get()).isEqualTo(KEY);
        assertThat(contentType.get()).startsWith("application/json");
        String json = body.get();
        assertThat(JsonPath.<String>read(json, "$.sender.email")).isEqualTo("sender@example.com");
        assertThat(JsonPath.<String>read(json, "$.sender.name")).isEqualTo("Fraud Detection");
        assertThat(JsonPath.<String>read(json, "$.to[0].email")).isEqualTo("minh@example.com");
        assertThat(JsonPath.<String>read(json, "$.subject")).isEqualTo("Mã \"OTP\"");
        assertThat(JsonPath.<String>read(json, "$.textContent")).isEqualTo("Mã: 123456\nDòng 2");
        assertThat(JsonPath.<String>read(json, "$.htmlContent")).isEqualTo("<p>Mã: <b>123456</b></p>");
        assertThat(sender.toString()).doesNotContain(KEY);
    }

    @Test
    void anErrorStatusIsAMailSendException() throws IOException {
        BrevoMailSender sender = new BrevoMailSender(start(401, 0), KEY, "sender@example.com", "Fraud Detection");

        assertThatThrownBy(() -> sender.send(mail()))
                .isInstanceOf(MailSendException.class)
                .hasMessageContaining("401")
                .hasMessageNotContaining(KEY);
    }

    @Test
    void aSlowServerTimesOutInsteadOfHanging() throws IOException {
        BrevoMailSender sender = new BrevoMailSender(start(201, 7_000), KEY, "sender@example.com", "Fraud Detection");
        long started = System.nanoTime();

        assertThatThrownBy(() -> sender.send(mail())).isInstanceOf(MailSendException.class);
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(6_500);
    }

    @Test
    void nothingListeningIsAMailSendException() {
        BrevoMailSender sender = new BrevoMailSender("http://127.0.0.1:1", KEY, "sender@example.com", "Fraud Detection");

        assertThatThrownBy(() -> sender.send(mail())).isInstanceOf(MailSendException.class);
    }

    @Test
    void jsonEscapesControlAndSeparatorCharacters() {
        assertThat(BrevoMailSender.Json.string("a\"b\\c\n\r\t\u0001 "))
                .isEqualTo("\"a\\\"b\\\\c\\n\\r\\t\\u0001\\u2028\"");
    }

    private static OutgoingMail mail() {
        return new OutgoingMail("minh@example.com", "s", "t", "<p>t</p>");
    }

    private String start(int status, long delayMillis) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            method.set(exchange.getRequestMethod());
            path.set(exchange.getRequestURI().getPath());
            apiKey.set(exchange.getRequestHeaders().getFirst("api-key"));
            contentType.set(exchange.getRequestHeaders().getFirst("content-type"));
            try (InputStream in = exchange.getRequestBody()) {
                body.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] response = "{\"messageId\":\"<test@brevo>\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}
