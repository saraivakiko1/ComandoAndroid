package pt.tvtransfer;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.StrictMode;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class MainActivity extends Activity implements TransferServer.Listener {

    private static final int PORT = 8080;
    private static final int REQ_STORAGE = 1;

    private TransferServer server;
    private TextView addressView, statusView, emptyView;
    private ArrayAdapter<ReceivedFile> adapter;
    private final List<ReceivedFile> files = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Até ao Android 9 os ficheiros são abertos com file://; isto evita o bloqueio do sistema.
        if (Build.VERSION.SDK_INT < 29) {
            StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().build());
        }

        addressView = findViewById(R.id.address);
        statusView = findViewById(R.id.status);
        emptyView = findViewById(R.id.empty);
        ListView list = findViewById(R.id.files);

        adapter = new ArrayAdapter<ReceivedFile>(this, android.R.layout.simple_list_item_1, files) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(0xFFFFFFFF);
                tv.setTextSize(20);
                return tv;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                open(files.get(position));
            }
        });

        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
        }

        server = new TransferServer(this, PORT, this);
        try {
            server.start();
            statusView.setText("Pronto a receber.");
        } catch (IOException e) {
            statusView.setText("Não consegui abrir a porta " + PORT + ": " + e.getMessage());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        String ip = localIp();
        addressView.setText(ip != null ? "http://" + ip + ":" + PORT : "Sem rede");
    }

    @Override
    protected void onDestroy() {
        if (server != null) server.stop();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        if (requestCode == REQ_STORAGE && (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED)) {
            statusView.setText("Sem permissão de armazenamento não consigo guardar ficheiros.");
        }
    }

    // ---------- eventos do servidor (chegam noutra thread) ----------

    @Override
    public void onReceived(final ReceivedFile file) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                files.add(0, file);
                adapter.notifyDataSetChanged();
                emptyView.setVisibility(View.GONE);
                Toast.makeText(MainActivity.this, "Recebido: " + file.name, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    public void onStatus(final String message) {
        runOnUiThread(new Runnable() {
            @Override public void run() { statusView.setText(message); }
        });
    }

    // ---------- abrir / instalar ----------

    private void open(ReceivedFile f) {
        if (f.isApk() && Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, "Autoriza a instalação de apps desta app e volta a carregar no ficheiro.",
                    Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException e) {
                try {
                    startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
                } catch (ActivityNotFoundException ignored) {
                    statusView.setText("Ativa 'Fontes desconhecidas' para esta app nas Definições da box.");
                }
            }
            return;
        }

        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(f.uri, f.mime);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Não há nenhuma app na box para abrir este tipo de ficheiro.",
                    Toast.LENGTH_LONG).show();
        }
    }

    // ---------- IP local (Wi-Fi ou cabo) ----------

    private static String localIp() {
        try {
            String fallback = null;
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    if (a.isSiteLocalAddress()) return a.getHostAddress();
                    if (fallback == null) fallback = a.getHostAddress();
                }
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }
}
