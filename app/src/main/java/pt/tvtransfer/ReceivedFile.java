package pt.tvtransfer;

import android.net.Uri;

import java.util.Locale;

/** Um ficheiro que chegou à box. */
public class ReceivedFile {
    public final String name;
    public final long size;
    public final Uri uri;
    public final String mime;

    public ReceivedFile(String name, long size, Uri uri, String mime) {
        this.name = name;
        this.size = size;
        this.uri = uri;
        this.mime = mime;
    }

    public boolean isApk() {
        return "application/vnd.android.package-archive".equals(mime)
                || name.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    public static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.ROOT, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.ROOT, "%.1f MB", mb);
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }

    @Override
    public String toString() {
        return (isApk() ? "📦  " : "📄  ") + name + "   (" + humanSize(size) + ")";
    }
}
