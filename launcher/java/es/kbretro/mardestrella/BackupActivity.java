package es.kbretro.mardestrella;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Copias de seguridad en .zip de las partidas de Sea of Stars (SAF). */
public class BackupActivity extends Activity {
    private static final int REQ_EXPORT = 5101;
    private static final int REQ_IMPORT = 5102;
    private TextView estado;
    private Button[] botones;
    private int filaIndice = 0;
    private Object backCallbackToken = null;
    private long ultimoStickMs = 0L;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        backCallbackToken = Estilo.registrarBack(this, this::finish);

        FrameLayout raiz = new FrameLayout(this);
        raiz.setBackgroundColor(Estilo.FONDO);

        ImageView fondo = new ImageView(this);
        fondo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bg = Estilo.fondoPantalla(this);
        if (bg != null) fondo.setImageBitmap(bg);
        fondo.setAlpha(0.35f);
        raiz.addView(fondo, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setBackground(Estilo.panel(this));
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        Estilo.aplicarPaddingPanel(panel, this);

        TextView titulo = Estilo.texto(this, Idioma.t(this, "Copias de seguridad"), 19, Estilo.AMBAR, true);
        titulo.setShadowLayer(6, 0, 0, Estilo.CARMESI);
        panel.addView(titulo);

        estado = Estilo.texto(this, "Mardestrella v" + Ajustes.VERSION, 12.5f, Estilo.TENUE, false);
        estado.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpe = new LinearLayout.LayoutParams(-1, -2);
        lpe.topMargin = Estilo.dp(this, 8);
        lpe.bottomMargin = Estilo.dp(this, 16);
        panel.addView(estado, lpe);

        Button btnExp = Estilo.boton(this, Idioma.t(this, "Exportar partidas (.zip)"), true);
        btnExp.setOnClickListener(v -> {
            filaIndice = 0;
            enfocarActual();
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip");
            i.putExtra(Intent.EXTRA_TITLE, "SeaOfStars-Saves-Backup.zip");
            startActivityForResult(i, REQ_EXPORT);
        });
        Estilo.foco(btnExp, 8, () -> filaIndice = 0);

        Button btnImp = Estilo.boton(this, Idioma.t(this, "Importar partidas (.zip)"), false);
        btnImp.setOnClickListener(v -> {
            filaIndice = 1;
            enfocarActual();
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip");
            startActivityForResult(i, REQ_IMPORT);
        });
        Estilo.foco(btnImp, 8, () -> filaIndice = 1);

        String autoFecha = Ajustes.fechaAutoBackup(this);
        String txtRestoreAuto = Idioma.t(this, "⚡  Restaurar copia automática")
                + (autoFecha.isEmpty() ? "" : ("  (" + autoFecha + ")"));
        Button btnAutoRestore = Estilo.boton(this, txtRestoreAuto, false);
        btnAutoRestore.setOnClickListener(v -> {
            filaIndice = 2;
            enfocarActual();
            int n = Ajustes.restaurarAutoBackup(this);
            if (n > 0) {
                estado.setText(Idioma.t(this, "Copia automática restaurada.") + " (" + n + ")");
            } else if (n == 0) {
                estado.setText(Idioma.t(this, "No hay copia automática todavía."));
            } else {
                estado.setText(Idioma.t(this, "Error al restaurar la copia automática."));
            }
        });
        Estilo.foco(btnAutoRestore, 8, () -> filaIndice = 2);

        Button btnAutoSave = Estilo.boton(this, Idioma.t(this, "⚡  Crear copia automática ahora"), false);
        btnAutoSave.setOnClickListener(v -> {
            filaIndice = 3;
            enfocarActual();
            int n = Ajustes.crearAutoBackup(this);
            if (n > 0) {
                String f = Ajustes.fechaAutoBackup(this);
                btnAutoRestore.setText(Idioma.t(this, "⚡  Restaurar copia automática")
                        + (f.isEmpty() ? "" : ("  (" + f + ")")));
                estado.setText(Idioma.t(this, "Copia automática creada.") + " (" + n + ")");
            } else {
                estado.setText(Idioma.t(this, "No se encontraron partidas en el almacenamiento de la app."));
            }
        });
        Estilo.foco(btnAutoSave, 8, () -> filaIndice = 3);

        Button btnVolver = Estilo.boton(this, Idioma.t(this, "Volver"), false);
        btnVolver.setOnClickListener(v -> {
            filaIndice = 4;
            enfocarActual();
            finish();
        });
        Estilo.foco(btnVolver, 8, () -> filaIndice = 4);

        botones = new Button[] { btnExp, btnImp, btnAutoRestore, btnAutoSave, btnVolver };

        LinearLayout.LayoutParams lpBtn = new LinearLayout.LayoutParams(-1, -2);
        lpBtn.setMargins(Estilo.dp(this, 10), Estilo.dp(this, 5), Estilo.dp(this, 10), Estilo.dp(this, 5));
        panel.addView(btnExp, lpBtn);
        panel.addView(btnImp, lpBtn);
        panel.addView(btnAutoRestore, lpBtn);
        panel.addView(btnAutoSave, lpBtn);
        panel.addView(btnVolver, lpBtn);

        int[] sz = Estilo.tamanoPanel(this, true);
        raiz.addView(panel, new FrameLayout.LayoutParams(sz[0], -2, Gravity.CENTER));
        setContentView(raiz);
        Estilo.pantallaCompleta(this);
        enfocarActual();
    }

    @Override protected void onDestroy() {
        Estilo.desregistrarBack(this, backCallbackToken);
        backCallbackToken = null;
        super.onDestroy();
    }

    private void enfocarActual() {
        if (botones == null || botones.length == 0) return;
        for (int i = 0; i < botones.length; i++) {
            Estilo.marcarEnfocado(botones[i], i == filaIndice);
        }
        botones[filaIndice].requestFocus();
    }

    private void addDirToZip(File root, File cur, ZipOutputStream zos, int[] count) throws Exception {
        File[] list = cur.listFiles();
        if (list == null) return;
        byte[] buf = new byte[8192];
        for (File f : list) {
            if (f.getName().equals("mardestrella.ini")) continue;
            if (f.isDirectory()) {
                addDirToZip(root, f, zos, count);
            } else {
                String rel = root.toURI().relativize(f.toURI()).getPath();
                zos.putNextEntry(new ZipEntry(rel));
                try (FileInputStream fis = new FileInputStream(f)) {
                    int n;
                    while ((n = fis.read(buf)) > 0) zos.write(buf, 0, n);
                }
                zos.closeEntry();
                count[0]++;
            }
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        File root = Ajustes.carpetaDatos(this);
        if (req == REQ_EXPORT) {
            try (OutputStream os = getContentResolver().openOutputStream(uri);
                 ZipOutputStream zos = new ZipOutputStream(os)) {
                int[] count = { 0 };
                addDirToZip(root, root, zos, count);
                estado.setText(count[0] > 0
                        ? Idioma.t(this, "Copia exportada correctamente.") + " (" + count[0] + ")"
                        : Idioma.t(this, "No se encontraron partidas en el almacenamiento de la app."));
            } catch (Throwable t) {
                estado.setText(Idioma.t(this, "Error al exportar la copia."));
            }
        } else if (req == REQ_IMPORT) {
            try (InputStream is = getContentResolver().openInputStream(uri);
                 ZipInputStream zis = new ZipInputStream(is)) {
                String rootCanon = root.getCanonicalPath();
                byte[] buf = new byte[8192];
                int count = 0;
                ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    if (ze.isDirectory()) continue;
                    File out = new File(root, ze.getName());
                    if (!out.getCanonicalPath().startsWith(rootCanon + File.separator)) continue; // Zip Slip guard
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                    }
                    count++;
                }
                estado.setText(Idioma.t(this, "Copia importada correctamente.") + " (" + count + ")");
            } catch (Throwable t) {
                estado.setText(Idioma.t(this, "Error al importar la copia."));
            }
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event == null) return super.dispatchKeyEvent(null);
        int kc = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean primer = event.getRepeatCount() == 0;

        if (kc == KeyEvent.KEYCODE_BACK || Ajustes.esBotonCancelar(this, kc)) {
            if (down && primer) finish();
            return true;
        }
        if (kc == KeyEvent.KEYCODE_DPAD_UP || kc == KeyEvent.KEYCODE_W) {
            if (down && botones != null && botones.length > 0) {
                filaIndice = (filaIndice + botones.length - 1) % botones.length;
                enfocarActual();
            }
            return true;
        }
        if (kc == KeyEvent.KEYCODE_DPAD_DOWN || kc == KeyEvent.KEYCODE_S) {
            if (down && botones != null && botones.length > 0) {
                filaIndice = (filaIndice + 1) % botones.length;
                enfocarActual();
            }
            return true;
        }
        if (Ajustes.esBotonConfirmar(this, kc)) {
            if (down && primer && botones != null && filaIndice >= 0 && filaIndice < botones.length) {
                botones[filaIndice].performClick();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (event != null) {
            int src = event.getSource();
            boolean esMando = (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    || (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD;
            if (esMando && botones != null && botones.length > 0) {
                float y = Math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_Y)) > Math.abs(event.getAxisValue(MotionEvent.AXIS_Y))
                        ? event.getAxisValue(MotionEvent.AXIS_HAT_Y) : event.getAxisValue(MotionEvent.AXIS_Y);
                long now = SystemClock.uptimeMillis();
                if (Math.abs(y) > 0.55f && now - ultimoStickMs >= 190L) {
                    ultimoStickMs = now;
                    filaIndice = (filaIndice + (y > 0f ? 1 : botones.length - 1)) % botones.length;
                    enfocarActual();
                } else if (Math.abs(y) < 0.25f) {
                    ultimoStickMs = 0L;
                }
                return true;
            }
        }
        return super.dispatchGenericMotionEvent(event);
    }
}
