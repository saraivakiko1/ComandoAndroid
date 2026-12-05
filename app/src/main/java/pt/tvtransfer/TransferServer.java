package pt.tvtransfer;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Servidor HTTP mínimo (sem bibliotecas externas).
 *   GET  /                 -> página de envio
 *   GET  /list             -> JSON com os ficheiros recebidos
 *   POST /upload?name=X    -> corpo do pedido = conteúdo do ficheiro
 */
public class TransferServer {

    public interface Listener {
        void onReceived(ReceivedFile file);
        void onStatus(String message);
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Charset LATIN1 = Charset.forName("ISO-8859-1");

    private final Context ctx;
    private final int port;
    private final Listener listener;
    private final List<ReceivedFile> received = new ArrayList<>();

    private ServerSocket server;
    private ExecutorService pool;
    private volatile boolean running;

    public TransferServer(Context ctx, int port, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.port = port;
        this.listener = listener;
    }

    public synchronized void start() throws IOException {
        if (running) return;
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(port));
        pool = Executors.newCachedThreadPool();
        running = true;
        pool.execute(new Runnable() {
            @Override public void run() { acceptLoop(); }
        });
    }

    public synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        if (pool != null) pool.shutdownNow();
    }

    private void acceptLoop() {
        while (running) {
            try {
                final Socket s = server.accept();
                pool.execute(new Runnable() {
                    @Override public void run() { handle(s); }
                });
            } catch (IOException e) {
                if (running) listener.onStatus("Erro no servidor: " + e.getMessage());
            }
        }
    }

    private void handle(Socket socket) {
        try {
            socket.setSoTimeout(60_000);
            InputStream in = new BufferedInputStream(socket.getInputStream(), 64 * 1024);
            OutputStream out = socket.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) { send(out, 400, "text/plain", "Pedido inválido"); return; }
            String method = parts[0].toUpperCase(Locale.ROOT);
            String target = parts[1];

            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int c = line.indexOf(':');
                if (c > 0) headers.put(line.substring(0, c).trim().toLowerCase(Locale.ROOT), line.substring(c + 1).trim());
            }

            String path = target;
            String query = "";
            int q = target.indexOf('?');
            if (q >= 0) { path = target.substring(0, q); query = target.substring(q + 1); }

            if (method.equals("GET") && (path.equals("/") || path.equals("/index.html"))) {
                send(out, 200, "text/html; charset=utf-8", readAsset("index.html"));
            } else if (method.equals("GET") && path.equals("/list")) {
                send(out, 200, "application/json; charset=utf-8", listJson());
            } else if (method.equals("POST") && path.equals("/upload")) {
                handleUpload(in, out, headers, parseQuery(query));
            } else {
                send(out, 404, "text/plain", "Não encontrado");
            }
        } catch (IOException e) {
            listener.onStatus("Envio falhou: " + e.getMessage());
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private void handleUpload(InputStream in, OutputStream out, Map<String, String> headers,
                              Map<String, String> params) throws IOException {
        String lenHeader = headers.get("content-length");
        if (lenHeader == null) { send(out, 411, "text/plain", "Falta Content-Length"); return; }
        long length;
        try { length = Long.parseLong(lenHeader); }
        catch (NumberFormatException e) { send(out, 400, "text/plain", "Content-Length inválido"); return; }

        String name = sanitize(params.get("name"));
        listener.onStatus("A receber " + name + " (" + ReceivedFile.humanSize(length) + ")…");

        ReceivedFile f = FileSaver.save(ctx, name, in, length);
        synchronized (received) { received.add(0, f); }
        listener.onReceived(f);
        listener.onStatus("Recebido: " + f.name);
        send(out, 200, "application/json; charset=utf-8", "{\"ok\":true,\"name\":" + json(f.name) + "}");
    }

    private String listJson() {
        StringBuilder sb = new StringBuilder("[");
        synchronized (received) {
            for (int i = 0; i < received.size(); i++) {
                ReceivedFile f = received.get(i);
                if (i > 0) sb.append(',');
                sb.append("{\"name\":").append(json(f.name)).append(",\"size\":").append(f.size).append('}');
            }
        }
        return sb.append(']').toString();
    }

    private String readAsset(String file) throws IOException {
        InputStream is = ctx.getAssets().open(file);
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = is.read(b)) > 0) bo.write(b, 0, n);
            return new String(bo.toByteArray(), UTF8);
        } finally {
            is.close();
        }
    }

    // ---------- utilitários ----------

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') bo.write(b);
            if (bo.size() > 16 * 1024) throw new IOException("Cabeçalho demasiado grande");
        }
        if (b == -1 && bo.size() == 0) return null;
        return new String(bo.toByteArray(), LATIN1);
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> m = new HashMap<>();
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) continue;
            int e = pair.indexOf('=');
            String k = e >= 0 ? pair.substring(0, e) : pair;
            String v = e >= 0 ? pair.substring(e + 1) : "";
            try {
                m.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
            } catch (UnsupportedEncodingException | IllegalArgumentException ignored) {}
        }
        return m;
    }

    private static String sanitize(String name) {
        if (name == null) name = "";
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) name = name.substring(slash + 1);
        name = name.replaceAll("[:*?\"<>|\\x00-\\x1F]", "_").trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) name = "ficheiro";
        return name;
    }

    private static String json(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    private static void send(OutputStream out, int code, String type, String body) throws IOException {
        byte[] data = body.getBytes(UTF8);
        String reason = code == 200 ? "OK" : code == 404 ? "Not Found" : code == 411 ? "Length Required" : "Bad Request";
        String head = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + data.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(LATIN1));
        out.write(data);
        out.flush();
    }
}
