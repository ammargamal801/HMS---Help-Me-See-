package org.hms.prototype;

import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Minimal HTTP/1.1 GET over an already connected socket, used only for the device API.
 * Understands Content-Length, chunked and close-delimited bodies. Never follows redirects.
 */
final class DeviceHttp {
    static final class Response {
        final int code;
        final String contentType;
        final byte[] body;

        Response(int code, String contentType, byte[] body) {
            this.code = code;
            this.contentType = contentType;
            this.body = body;
        }
    }

    interface Cancel {
        boolean isCancelled();
    }

    private static final int MAX_HEADER_BYTES = 8192;

    private DeviceHttp() {}

    /**
     * @param keyValue value for the X-HMS-Key header; required while DeviceAuth.APPROVED. Never logged.
     * @throws IOException on any protocol problem, timeout, cancellation or oversize body
     */
    static Response get(Socket socket, String host, String path, String keyValue,
                        int maxBody, long deadline, Cancel cancel) throws IOException {
        // Never send an unauthenticated request while authentication is required.
        if (DeviceAuth.APPROVED && !DeviceAuth.isValidKey(keyValue)) {
            throw new IOException("Device key missing or invalid; request not sent");
        }
        StringBuilder request = new StringBuilder()
                .append("GET ").append(path).append(" HTTP/1.1\r\n")
                .append("Host: ").append(host).append("\r\n")
                .append("Accept: */*\r\n")
                .append("Connection: close\r\n");
        if (keyValue != null) request.append(DeviceAuth.HEADER).append(": ").append(keyValue).append("\r\n");
        request.append("\r\n");
        OutputStream out = socket.getOutputStream();
        out.write(request.toString().getBytes(StandardCharsets.US_ASCII));
        out.flush();

        InputStream in = socket.getInputStream();
        String[] head = readHead(in, deadline, cancel).split("\r\n");
        String[] status = head[0].split(" ", 3);
        if (status.length < 2 || !status[0].startsWith("HTTP/1.")) throw new IOException("Bad status line");
        int code;
        try {
            code = Integer.parseInt(status[1]);
        } catch (NumberFormatException error) {
            throw new IOException("Bad status code");
        }
        String contentType = null;
        long length = -1;
        boolean chunked = false;
        for (int i = 1; i < head.length; i++) {
            int colon = head[i].indexOf(':');
            if (colon <= 0) continue;
            String name = head[i].substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = head[i].substring(colon + 1).trim();
            switch (name) {
                case "content-type": contentType = value; break;
                case "content-length":
                    try {
                        length = Long.parseLong(value);
                    } catch (NumberFormatException error) {
                        throw new IOException("Bad Content-Length");
                    }
                    break;
                case "transfer-encoding": chunked = value.toLowerCase(Locale.ROOT).contains("chunked"); break;
                default: break;
            }
        }
        if (code != 200) return new Response(code, contentType, new byte[0]);
        if (length > maxBody) throw new IOException("Response too large");

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (chunked) readChunked(in, body, maxBody, deadline, cancel);
        else readPlain(in, body, length, maxBody, deadline, cancel);
        return new Response(code, contentType, body.toByteArray());
    }

    private static int read(InputStream in, long deadline, Cancel cancel) throws IOException {
        if (cancel.isCancelled() || SystemClock.elapsedRealtime() > deadline) {
            throw new IOException("Response aborted: stopped or too slow");
        }
        return in.read();
    }

    private static String readHead(InputStream in, long deadline, Cancel cancel) throws IOException {
        StringBuilder head = new StringBuilder();
        while (head.length() < MAX_HEADER_BYTES) {
            int next = read(in, deadline, cancel);
            if (next == -1) throw new IOException("Connection closed in headers");
            head.append((char) next);
            int n = head.length();
            if (n >= 4 && head.charAt(n - 4) == '\r' && head.charAt(n - 3) == '\n'
                    && head.charAt(n - 2) == '\r' && head.charAt(n - 1) == '\n') {
                return head.substring(0, n - 4);
            }
        }
        throw new IOException("Headers too large");
    }

    private static void readPlain(InputStream in, ByteArrayOutputStream body, long length,
                                  int maxBody, long deadline, Cancel cancel) throws IOException {
        byte[] chunk = new byte[8192];
        while (length < 0 || body.size() < length) {
            if (cancel.isCancelled() || SystemClock.elapsedRealtime() > deadline) {
                throw new IOException("Response aborted: stopped or too slow");
            }
            int wanted = length < 0 ? chunk.length : (int) Math.min(chunk.length, length - body.size());
            int count = in.read(chunk, 0, wanted);
            if (count == -1) {
                if (length >= 0) throw new IOException("Truncated body");
                break; // close-delimited body
            }
            body.write(chunk, 0, count);
            if (body.size() > maxBody) throw new IOException("Response too large");
        }
        if (body.size() == 0) throw new IOException("Empty body");
    }

    private static void readChunked(InputStream in, ByteArrayOutputStream body, int maxBody,
                                    long deadline, Cancel cancel) throws IOException {
        while (true) {
            String line = readLine(in, deadline, cancel);
            int semicolon = line.indexOf(';');
            if (semicolon >= 0) line = line.substring(0, semicolon);
            int size;
            try {
                size = Integer.parseInt(line.trim(), 16);
            } catch (NumberFormatException error) {
                throw new IOException("Bad chunk size");
            }
            if (size < 0) throw new IOException("Bad chunk size");
            if (size == 0) break;
            if (body.size() + (long) size > maxBody) throw new IOException("Response too large");
            for (int i = 0; i < size; i++) {
                int next = read(in, deadline, cancel);
                if (next == -1) throw new IOException("Truncated chunk");
                body.write(next);
            }
            if (!readLine(in, deadline, cancel).isEmpty()) throw new IOException("Bad chunk end");
        }
        if (body.size() == 0) throw new IOException("Empty body");
    }

    private static String readLine(InputStream in, long deadline, Cancel cancel) throws IOException {
        StringBuilder line = new StringBuilder();
        while (line.length() < 64) {
            int next = read(in, deadline, cancel);
            if (next == -1) throw new IOException("Connection closed in chunk header");
            if (next == '\n') {
                int n = line.length();
                if (n > 0 && line.charAt(n - 1) == '\r') line.setLength(n - 1);
                return line.toString();
            }
            line.append((char) next);
        }
        throw new IOException("Chunk header too long");
    }
}
