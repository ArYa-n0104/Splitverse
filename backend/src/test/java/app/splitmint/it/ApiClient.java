package app.splitmint.it;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** A browser-like client: keeps cookies and echoes the XSRF-TOKEN cookie, the same way the React app does. */
class ApiClient {
    static final ObjectMapper JSON = new ObjectMapper();
    final String base;
    final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    final HttpClient http;

    record Res(int status, JsonNode body, HttpResponse<byte[]> raw) {
        String header(String name) { return raw.headers().firstValue(name).orElse(null); }
    }

    ApiClient(String base) {
        this.base = base;
        this.http = HttpClient.newBuilder().cookieHandler(cookies).build();
        call("GET", "/api/auth/csrf", null, Map.of(), true);
    }

    String xsrf() {
        return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue).findFirst().orElse("");
    }

    Res get(String path) { return call("GET", path, null, Map.of(), true); }
    Res post(String path, Object body) { return call("POST", path, body, Map.of(), true); }
    Res post(String path, Object body, Map<String, String> headers) { return call("POST", path, body, headers, true); }
    Res put(String path, Object body) { return call("PUT", path, body, Map.of(), true); }
    Res patch(String path, Object body) { return call("PATCH", path, body, Map.of(), true); }
    Res delete(String path) { return call("DELETE", path, null, Map.of(), true); }
    Res postWithoutCsrf(String path, Object body) { return call("POST", path, body, Map.of(), false); }

    Res call(String method, String path, Object body, Map<String, String> headers, boolean csrf) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                    .header("Content-Type", "application/json").header("Accept", "application/json");
            if (csrf) b.header("X-XSRF-TOKEN", xsrf());
            headers.forEach(b::header);
            return wrap(http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray()));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    Res upload(String path, String filename, String contentType, byte[] data) {
        return upload(path, filename, contentType, data, Map.of());
    }

    Res upload(String path, String filename, String contentType, byte[] data, Map<String, String> fields) {
        try {
            String boundary = "----splitmint" + System.nanoTime();
            var out = new java.io.ByteArrayOutputStream();
            for (var f : fields.entrySet())
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + f.getKey() + "\"\r\n\r\n"
                        + f.getValue() + "\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + filename
                    + "\"\r\nContent-Type: " + contentType + "\r\n\r\n").getBytes());
            out.write(data);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes());
            HttpRequest r = HttpRequest.newBuilder(URI.create(base + path))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header("X-XSRF-TOKEN", xsrf()).build();
            return wrap(http.send(r, HttpResponse.BodyHandlers.ofByteArray()));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** Opens a Server-Sent Events stream and hands every line to the queue as it arrives. */
    java.util.concurrent.CompletableFuture<HttpResponse<Void>> stream(String path, java.util.concurrent.BlockingQueue<String> lines) {
        HttpRequest r = HttpRequest.newBuilder(URI.create(base + path)).header("Accept", "text/event-stream").GET().build();
        return http.sendAsync(r, HttpResponse.BodyHandlers.fromLineSubscriber(new java.util.concurrent.Flow.Subscriber<String>() {
            public void onSubscribe(java.util.concurrent.Flow.Subscription s) { s.request(Long.MAX_VALUE); }
            public void onNext(String line) { lines.add(line); }
            public void onError(Throwable t) { lines.add("<error>"); }
            public void onComplete() { lines.add("<closed>"); }
        }));
    }

    private static Res wrap(HttpResponse<byte[]> r) {
        JsonNode node = null;
        String ct = r.headers().firstValue("Content-Type").orElse("");
        if (r.body().length > 0 && ct.contains("json")) node = JSON.readTree(r.body());
        return new Res(r.statusCode(), node, r);
    }
}
