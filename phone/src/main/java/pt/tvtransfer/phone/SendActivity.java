package pt.tvtransfer.phone;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SendActivity extends Activity {

    private static final int REQ_PICK = 10;
    private static final int DEFAULT_PORT = 8080;

    private EditText ipField;
    private TextView connView, currentView, logView;
    private ProgressBar progress;
    private Button pickButton;

    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private int queued = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_send);

        prefs = getSharedPreferences("config", MODE_PRIVATE);
        ipField = findViewById(R.id.ip);
        connView = findViewById(R.id.conn);
        currentView = findViewById(R.id.current);
        logView = findViewById(R.id.log);
        progress = findViewById(R.id.progress);
        pickButton = findViewById(R.id.pick);

        ipField.setText(prefs.getString("ip", ""));

        findViewById(R.id.test).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { testConnection(); }
        });
        pickButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickFiles(); }
        });

        handleShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShare(intent);
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }

    // ---------- endereço ----------

    /** Aceita "192.168.1.50", "192.168.1.50:8080" ou "http://192.168.1.50:8080/". */
    private String baseUrl() {
        String s = ipField.getText().toString().trim();
        if (s.isEmpty()) return null;
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://" + s;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        String hostPart = s.substring(s.indexOf("://") + 3);
        if (!hostPart.contains(":")) s = s + ":" + DEFAULT_PORT;
        prefs.edit().putString("ip", ipField.getText().toString().trim()).apply();
        return s;
    }

    private void testConnection() {
        final String base = baseUrl();
        if (base == null) { connView.setText("Escreve o IP da box."); return; }
        connView.setText("A testar " + base + "…");
        new Thread(new Runnable() {
            @Override public void run() {
                String msg;
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(base + "/list").openConnection();
                    c.setConnectTimeout(4000);
                    c.setReadTimeout(4000);
                    int code = c.getResponseCode();
                    c.disconnect();
                    msg = code == 200 ? "✓ Ligado à box" : "A box respondeu com erro " + code;
                } catch (IOException e) {
                    msg = "✗ Sem ligação. A app está aberta na box? Mesma rede Wi-Fi?";
                }
                final String m = msg;
                ui.post(new Runnable() { @Override public void run() { connView.setText(m); } });
            }
        }).start();
    }

    // ---------- escolher / partilhar ----------

    private void pickFiles() {
        if (baseUrl() == null) { connView.setText("Escreve primeiro o IP da box."); return; }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, REQ_PICK);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        enqueue(uris);
    }

    @SuppressWarnings("deprecation")
    private void handleShare(Intent intent) {
        if (intent == null) return;
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) uris.addAll(list);
        } else {
            return;
        }
        intent.setAction(Intent.ACTION_MAIN); // não reenviar se a atividade for recriada
        if (uris.isEmpty()) return;
        if (baseUrl() == null) {
            Toast.makeText(this, "Escreve o IP da box e volta a partilhar.", Toast.LENGTH_LONG).show();
            return;
        }
        enqueue(uris);
    }

    // ---------- envio ----------

    private void enqueue(List<Uri> uris) {
        final String base = baseUrl();
        if (base == null || uris.isEmpty()) return;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        for (final Uri uri : uris) {
            queued++;
            worker.execute(new Runnable() {
                @Override public void run() { upload(base, uri); }
            });
        }
        refreshQueueLabel();
    }

    private void upload(String base, Uri uri) {
        String name = "ficheiro";
        File temp = null;
        HttpURLConnection c = null;
        try {
            long size = -1;
            Cursor cur = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null);
            if (cur != null) {
                try {
                    if (cur.moveToFirst()) {
                        if (!cur.isNull(0)) name = cur.getString(0);
                        if (!cur.isNull(1)) size = cur.getLong(1);
                    }
                } finally {
                    cur.close();
                }
            }
            if (name.equals("ficheiro") && uri.getLastPathSegment() != null) name = uri.getLastPathSegment();

            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) throw new IOException("não consegui ler o ficheiro");

            // A box precisa de saber o tamanho antes; se não o sabemos, copiamos primeiro.
            if (size < 0) {
                temp = File.createTempFile("envio", ".tmp", getCacheDir());
                OutputStream fo = new FileOutputStream(temp);
                try { copy(in, fo, -1, null); } finally { fo.close(); in.close(); }
                size = temp.length();
                in = new FileInputStream(temp);
            }

            final String shownName = name;
            setCurrent("A enviar " + shownName + " (" + human(size) + ")", 0);

            URL url = new URL(base + "/upload?name=" + URLEncoder.encode(name, "UTF-8").replace("+", "%20"));
            c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(120_000);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/octet-stream");
            c.setFixedLengthStreamingMode(size);

            OutputStream out = c.getOutputStream();
            try { copy(in, out, size, shownName); } finally { out.close(); in.close(); }

            int code = c.getResponseCode();
            if (code != 200) throw new IOException("a box respondeu " + code);
            log("✓ " + name + "  (" + human(size) + ")");
        } catch (final IOException e) {
            log("✗ " + name + ": " + e.getMessage());
        } finally {
            if (c != null) c.disconnect();
            if (temp != null) //noinspection ResultOfMethodCallIgnored
                temp.delete();
            ui.post(new Runnable() {
                @Override public void run() {
                    queued--;
                    refreshQueueLabel();
                }
            });
        }
    }

    private void copy(InputStream in, OutputStream out, long total, String name) throws IOException {
        byte[] buf = new byte[64 * 1024];
        long done = 0;
        int lastPct = -1;
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            done += n;
            if (total > 0 && name != null) {
                int pct = (int) (done * 100 / total);
                if (pct != lastPct) {
                    lastPct = pct;
                    setCurrent("A enviar " + name + " — " + pct + "%  (" + human(done) + " de " + human(total) + ")", pct);
                }
            }
        }
        out.flush();
    }

    // ---------- UI ----------

    private void setCurrent(final String text, final int pct) {
        ui.post(new Runnable() {
            @Override public void run() {
                currentView.setText(text);
                progress.setVisibility(View.VISIBLE);
                progress.setProgress(pct);
            }
        });
    }

    private void refreshQueueLabel() {
        if (queued <= 0) {
            queued = 0;
            progress.setVisibility(View.GONE);
            currentView.setText("");
            pickButton.setText("Escolher ficheiros e enviar");
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            pickButton.setText("Adicionar mais (" + queued + " na fila)");
        }
    }

    private void log(final String line) {
        ui.post(new Runnable() {
            @Override public void run() { logView.setText(line + "\n" + logView.getText()); }
        });
    }

    private static String human(long b) {
        if (b < 1024) return b + " B";
        double kb = b / 1024.0;
        if (kb < 1024) return String.format(Locale.ROOT, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.ROOT, "%.1f MB", mb);
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }
}
