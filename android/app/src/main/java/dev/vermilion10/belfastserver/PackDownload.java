package dev.vermilion10.belfastserver;

import android.util.Base64;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

final class PackDownload extends InputStream {

    private static final int MAX_RETRIES = 5;

    private final URL url;
    private HttpURLConnection connection;
    private InputStream in;
    private String version;
    private long position;
    private long length = -1;
    private int retries;

    PackDownload(URL url) throws IOException {
        this.url = url;
        connect();
    }

    long position() {
        return position;
    }

    long length() {
        return length;
    }

    private void connect() throws IOException {
        connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(30_000);
        connection.setRequestProperty("Accept-Encoding", "identity");
        if (url.getUserInfo() != null) {
            String user = URLDecoder.decode(url.getUserInfo().replace("+", "%2B"), "UTF-8");
            connection.setRequestProperty("Authorization", "Basic "
                    + Base64.encodeToString(user.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        }
        if (position > 0) {
            connection.setRequestProperty("Range", "bytes=" + position + "-");
            if (version != null) {
                connection.setRequestProperty("If-Range", version);
            }
        }
        int code = connection.getResponseCode();
        if (position > 0 && code == HttpURLConnection.HTTP_OK) {
            throw new RefusedException("the connection was lost and the host cannot resume the download");
        }
        if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
            if (code >= 500) {
                throw new IOException("the host answered " + code);
            }
            throw new RefusedException("the host answered " + code);
        }
        if (position == 0) {
            length = connection.getContentLengthLong();
            String tag = connection.getHeaderField("ETag");
            version = tag != null && !tag.startsWith("W/") ? tag : connection.getHeaderField("Last-Modified");
        }
        in = connection.getInputStream();
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] buffer, int offset, int count) throws IOException {
        while (true) {
            try {
                if (in == null) {
                    connect();
                }
                int n = in.read(buffer, offset, count);
                if (n < 0 && position < length) {
                    throw new IOException("the download ended early");
                }
                if (n > 0) {
                    position += n;
                    retries = 0;
                }
                return n;
            } catch (RefusedException e) {
                throw e;
            } catch (IOException e) {
                disconnect();
                if (++retries > MAX_RETRIES) {
                    throw e;
                }
                BelfastService.log("Asset pack: connection lost, resuming (" + retries + "/" + MAX_RETRIES + ")...");
                try {
                    Thread.sleep(2000L * retries);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    private void disconnect() {
        in = null;
        if (connection != null) {
            connection.disconnect();
        }
    }

    @Override
    public void close() {
        disconnect();
    }

    private static final class RefusedException extends IOException {
        RefusedException(String message) {
            super(message);
        }
    }
}
