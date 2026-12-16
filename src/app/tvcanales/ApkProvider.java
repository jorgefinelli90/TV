package app.tvcanales;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Le pasa al instalador de Android el APK de la actualización (desde Android 7 no se puede pasar un archivo directo).
 * Solo sirve ese archivo, solo para leer, y no es público: el instalador lo puede abrir porque la app le da permiso
 * para esa dirección cuando lo llama. Es un FileProvider mínimo, para no sumar androidx.
 */
public class ApkProvider extends ContentProvider {

    public static final String AUTHORITY = "app.tvcanales.update";
    private static final String NAME = "tvcanales.apk";
    private static final String TYPE = "application/vnd.android.package-archive";

    /** Dónde queda el APK bajado (en Android 7 o más nuevo). */
    public static File file(Context c) {
        return new File(new File(c.getCacheDir(), "update"), NAME);
    }

    public static Uri uri() {
        return Uri.parse("content://" + AUTHORITY + "/" + NAME);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File target(Uri uri) throws FileNotFoundException {
        if (uri == null || !("/" + NAME).equals(uri.getPath())) {
            throw new FileNotFoundException("no existe");
        }
        File f = file(getContext());
        if (!f.isFile()) {
            throw new FileNotFoundException("todavía no se bajó");
        }
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode == null || !mode.equals("r")) {
            throw new FileNotFoundException("solo lectura");
        }
        return ParcelFileDescriptor.open(target(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return TYPE;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f;
        try {
            f = target(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        MatrixCursor c = new MatrixCursor(new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        c.addRow(new Object[] {NAME, f.length()});
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
