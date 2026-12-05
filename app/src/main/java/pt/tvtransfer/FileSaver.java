package pt.tvtransfer;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/** Grava o que chega pela rede na pasta Downloads/EnviarParaTV. */
public final class FileSaver {
    public static final String FOLDER = "EnviarParaTV";

    private FileSaver() {}

    public static String mimeFor(String name) {
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (ext.equals("apk")) return "application/vnd.android.package-archive";
            String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (m != null) return m;
        }
        return "application/octet-stream";
    }

    /** Lê exatamente {@code length} bytes de {@code in} e guarda-os. */
    public static ReceivedFile save(Context ctx, String name, InputStream in, long length) throws IOException {
        String mime = mimeFor(name);
        if (Build.VERSION.SDK_INT >= 29) {
            return saveMediaStore(ctx, name, mime, in, length);
        }
        return saveLegacy(ctx, name, mime, in, length);
    }

    private static ReceivedFile saveMediaStore(Context ctx, String name, String mime,
                                               InputStream in, long length) throws IOException {
        ContentResolver cr = ctx.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("O sistema recusou criar o ficheiro");

        try {
            OutputStream os = cr.openOutputStream(uri);
            if (os == null) throw new IOException("Não consegui abrir o ficheiro para escrita");
            try {
                copy(in, os, length);
            } finally {
                os.close();
            }
        } catch (IOException e) {
            cr.delete(uri, null, null);
            throw e;
        }

        v.clear();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        cr.update(uri, v, null, null);

        // O sistema pode ter mudado o nome (ex.: "video (1).mp4") se já existia.
        String finalName = name;
        Cursor c = cr.query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null);
        if (c != null) {
            try {
                if (c.moveToFirst() && c.getString(0) != null) finalName = c.getString(0);
            } finally {
                c.close();
            }
        }
        return new ReceivedFile(finalName, length, uri, mime);
    }

    @SuppressWarnings("deprecation")
    private static ReceivedFile saveLegacy(Context ctx, String name, String mime,
                                           InputStream in, long length) throws IOException {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Não consegui criar a pasta " + dir + " (falta a permissão de armazenamento?)");
        }
        File f = unique(dir, name);
        OutputStream os = new FileOutputStream(f);
        try {
            copy(in, os, length);
        } catch (IOException e) {
            os.close();
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            throw e;
        }
        os.close();
        MediaScannerConnection.scanFile(ctx, new String[]{f.getAbsolutePath()}, new String[]{mime}, null);
        return new ReceivedFile(f.getName(), length, Uri.fromFile(f), mime);
    }

    private static File unique(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
    }

    private static void copy(InputStream in, OutputStream out, long length) throws IOException {
        byte[] buf = new byte[64 * 1024];
        long remaining = length;
        while (remaining > 0) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
            if (n < 0) throw new IOException("A ligação caiu a meio do envio");
            out.write(buf, 0, n);
            remaining -= n;
        }
        out.flush();
    }
}
