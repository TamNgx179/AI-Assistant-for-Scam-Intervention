package com.scamintervention.platform.common.mail;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Sends through Brevo's HTTPS API ({@code POST /v3/smtp/email}), so no SMTP port or own domain is
 * needed: the sender is an address verified in the Brevo account. The API key never leaves this class.
 */
public class BrevoMailSender implements MailSender {

    static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient client;
    private final URI endpoint;
    private final String apiKey;
    private final String from;
    private final String senderName;

    public BrevoMailSender(String baseUrl, String apiKey, String from, String senderName) {
        this.client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
        this.endpoint = URI.create(baseUrl.replaceAll("/+$", "") + "/v3/smtp/email");
        this.apiKey = apiKey;
        this.from = from;
        this.senderName = senderName;
    }

    @Override
    public void send(OutgoingMail mail) {
        String body = "{\"sender\":{\"name\":" + Json.string(senderName) + ",\"email\":" + Json.string(from) + "},"
                + "\"to\":[{\"email\":" + Json.string(mail.to()) + "}],"
                + "\"subject\":" + Json.string(mail.subject()) + ","
                + "\"textContent\":" + Json.string(mail.text()) + ","
                + "\"htmlContent\":" + Json.string(mail.html()) + "}";
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(TIMEOUT)
                .header("api-key", apiKey)
                .header("accept", "application/json")
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<Void> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.discarding());
        } catch (IOException e) {
            throw new MailSendException("Brevo request failed: " + e.getClass().getSimpleName(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MailSendException("Brevo request interrupted", e);
        }
        if (response.statusCode() / 100 != 2) {
            throw new MailSendException("Brevo answered HTTP " + response.statusCode());
        }
    }

    @Override
    public String toString() {
        return "BrevoMailSender[endpoint=" + endpoint + ", apiKey=***]";
    }

    /** Minimal JSON string encoder (RFC 8259), enough for this fixed document shape. */
    static final class Json {
        private Json() {
        }

        static String string(String value) {
            StringBuilder out = new StringBuilder(value.length() + 2).append('"');
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    default -> {
                        if (c < 0x20 || c == 0x2028 || c == 0x2029) {
                            out.append(String.format("\\u%04x", (int) c));
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
            return out.append('"').toString();
        }
    }
}
