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
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Copias de seguridad en .zip y carpeta fija SAF (Syncthing) de las partidas de Sea of Stars. */
public class BackupActivity extends Activity {
    private static final int REQ_EXPORT = 5101;
    private static final int REQ_IMPORT = 5102;
    private static final int REQ_PICK_TREE = 5103;
    private TextView estado;
    private LinearLayout contBotones;
    private Estilo.SmoothScrollView scrollBotones;
    private Button[] botones;
    private int filaIndice = 0;
    private Object backCallbackToken = null;
    private long ultimoStickMs = 0L;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ajustes.recargarDesdeIni(this);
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
        panel.setClipChildren(true);
        panel.setClipToPadding(true);
        Estilo.aplicarPaddingPanel(panel, this);

        TextView titulo = Estilo.texto(this, Idioma.t(this, "Copias de seguridad"), 19, Estilo.AMBAR, true);
        titulo.setShadowLayer(6, 0, 0, Estilo.CARMESI);
        panel.addView(titulo);

        estado = Estilo.texto(this, "Mardestrella v" + Ajustes.VERSION, 12.5f, Estilo.TENUE, false);
        estado.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpe = new LinearLayout.LayoutParams(-1, -2);
        lpe.topMargin = Estilo.dp(this, 6);
        lpe.bottomMargin = Estilo.dp(this, 10);
        panel.addView(estado, lpe);

        scrollBotones = new Estilo.SmoothScrollView(this);
        contBotones = new LinearLayout(this);
        contBotones.setOrientation(LinearLayout.VERTICAL);
        contBotones.setClipChildren(false);
        contBotones.setClipToPadding(false);
        int padH = Estilo.dp(this, 8);
        contBotones.setPadding(padH, Estilo.dp(this, 4), padH, Estilo.dp(this, 4));
        scrollBotones.addView(contBotones, new FrameLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams lpScroll = new LinearLayout.LayoutParams(-1, 0, 1f);
        panel.addView(scrollBotones, lpScroll);

        construirBotones();

        int[] sz = Estilo.tamanoPanel(this, true);
        int maxH = Math.min(sz[1], Math.round(getResources().getDisplayMetrics().heightPixels * 0.88f));
        raiz.addView(panel, new FrameLayout.LayoutParams(sz[0], maxH, Gravity.CENTER));
        setContentView(raiz);
        Estilo.pantallaCompleta(this);
        enfocarActual();
    }

    private void construirBotones() {
        if (contBotones == null) return;
        contBotones.removeAllViews();
        List<Button> lista = new ArrayList<>();

        Button btnExp = Estilo.boton(this, Idioma.t(this, "Guardar partidas (.zip)"), true);
        final int idxExp = lista.size();
        btnExp.setOnClickListener(v -> {
            filaIndice = idxExp;
            enfocarActual();
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip");
            i.putExtra(Intent.EXTRA_TITLE, "SeaOfStars-Saves-Backup.zip");
            startActivityForResult(i, REQ_EXPORT);
        });
        Estilo.foco(btnExp, 8, () -> { filaIndice = idxExp; scrollBotones.centrarSuave(btnExp); });
        lista.add(btnExp);

        Button btnImp = Estilo.boton(this, Idioma.t(this, "Cargar partidas (.zip)"), false);
        final int idxImp = lista.size();
        btnImp.setOnClickListener(v -> {
            filaIndice = idxImp;
            enfocarActual();
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip");
            startActivityForResult(i, REQ_IMPORT);
        });
        Estilo.foco(btnImp, 8, () -> { filaIndice = idxImp; scrollBotones.centrarSuave(btnImp); });
        lista.add(btnImp);

        String syncUri = Ajustes.syncTreeUri(this);
        String syncName = Ajustes.syncTreeName(this);
        String txtTree = syncUri.isEmpty()
                ? Idioma.t(this, "📁  Carpeta Syncthing / fija")
                : (Idioma.t(this, "📁  Carpeta:") + " " + (syncName.isEmpty() ? "SAF" : syncName));
        Button btnTree = Estilo.boton(this, txtTree, false);
        final int idxTree = lista.size();
        btnTree.setOnClickListener(v -> {
            filaIndice = idxTree;
            enfocarActual();
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
            startActivityForResult(i, REQ_PICK_TREE);
        });
        Estilo.foco(btnTree, 8, () -> { filaIndice = idxTree; scrollBotones.centrarSuave(btnTree); });
        lista.add(btnTree);

        if (!syncUri.isEmpty()) {
            Button btnSyncSave = Estilo.boton(this, Idioma.t(this, "⬆  Guardar en carpeta (.sos)"), false);
            final int idxSS = lista.size();
            btnSyncSave.setOnClickListener(v -> {
                filaIndice = idxSS;
                enfocarActual();
                int n = Ajustes.guardarEnCarpetaSync(this);
                if (n > 0) {
                    estado.setText(Idioma.t(this, "Partidas guardadas en la carpeta.") + " (" + n + ")");
                } else if (n == 0) {
                    estado.setText(Idioma.t(this, "No se encontraron partidas en el almacenamiento de la app."));
                } else {
                    estado.setText(Idioma.t(this, "Sin permisos en la carpeta. Vuelve a elegirla."));
                }
            });
            Estilo.foco(btnSyncSave, 8, () -> { filaIndice = idxSS; scrollBotones.centrarSuave(btnSyncSave); });
            lista.add(btnSyncSave);

            Button btnSyncLoad = Estilo.boton(this, Idioma.t(this, "⬇  Cargar desde carpeta (.sos)"), false);
            final int idxSL = lista.size();
            btnSyncLoad.setOnClickListener(v -> {
                filaIndice = idxSL;
                enfocarActual();
                int n = Ajustes.cargarDesdeCarpetaSync(this);
                if (n > 0) {
                    estado.setText(Idioma.t(this, "Partidas cargadas desde la carpeta.") + " (" + n + ")");
                } else if (n == 0) {
                    estado.setText(Idioma.t(this, "No hay partidas .sos en la carpeta."));
                } else {
                    estado.setText(Idioma.t(this, "Sin permisos en la carpeta. Vuelve a elegirla."));
                }
            });
            Estilo.foco(btnSyncLoad, 8, () -> { filaIndice = idxSL; scrollBotones.centrarSuave(btnSyncLoad); });
            lista.add(btnSyncLoad);
        }

        Button btnAuto = Estilo.boton(this, Idioma.t(this, "🕘  Restaurar copia automática"), false);
        final int idxAuto = lista.size();
        btnAuto.setOnClickListener(v -> {
            filaIndice = idxAuto;
            enfocarActual();
            elegirCopia();
        });
        Estilo.foco(btnAuto, 8, () -> { filaIndice = idxAuto; scrollBotones.centrarSuave(btnAuto); });
        lista.add(btnAuto);

        Button btnVolver = Estilo.boton(this, Idioma.t(this, "Volver"), false);
        final int idxVol = lista.size();
        btnVolver.setOnClickListener(v -> {
            filaIndice = idxVol;
            enfocarActual();
            finish();
        });
        Estilo.foco(btnVolver, 8, () -> { filaIndice = idxVol; scrollBotones.centrarSuave(btnVolver); });
        lista.add(btnVolver);

        botones = lista.toArray(new Button[0]);
        for (Button b : botones) {
            LinearLayout.LayoutParams lpBtn = new LinearLayout.LayoutParams(-1, -2);
            lpBtn.setMargins(Estilo.dp(this, 6), Estilo.dp(this, 4), Estilo.dp(this, 6), Estilo.dp(this, 4));
            contBotones.addView(b, lpBtn);
        }
        if (filaIndice >= botones.length) filaIndice = botones.length - 1;
        if (filaIndice < 0) filaIndice = 0;
    }

    private void elegirCopia() {
        final List<File> copias = Ajustes.copiasAutomaticas(this);
        if (copias.isEmpty()) {
            estado.setText(Idioma.t(this, "Todavía no hay copias automáticas."));
            return;
        }
        java.text.DateFormat fmt = java.text.DateFormat.getDateTimeInstance();
        String[] nombres = new String[copias.size()];
        for (int i = 0; i < nombres.length; i++) {
            File f = copias.get(i);
            nombres[i] = fmt.format(new java.util.Date(f.lastModified()))
                    + (f.getName().contains("antes_restaurar") ? " " + Idioma.t(this, "(antes de restaurar)") : "");
        }
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(
                this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(Idioma.t(this, "Elige la copia a restaurar"))
                .setItems(nombres, (d, i) -> {
                    int n = Ajustes.restaurarCopia(this, copias.get(i));
                    estado.setText(n > 0
                            ? Idioma.t(this, "Copia restaurada.") + " (" + n + ")"
                            : Idioma.t(this, "No se pudo restaurar la copia."));
                })
                .setNegativeButton(Idioma.t(this, "Cancelar"), null)
                .create();
        dlg.setOnDismissListener(d -> {
            Estilo.pantallaCompleta(this);
            enfocarActual();
        });
        dlg.show();
    }

    @Override protected void onResume() {
        super.onResume();
        Ajustes.recargarDesdeIni(this);
        Estilo.pantallaCompleta(this);
        MusicaLanzador.entrar(this);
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
        Button sel = botones[filaIndice];
        sel.requestFocus();
        if (scrollBotones != null) scrollBotones.centrarSuave(sel);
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

    private static String nombreCarpetaLegible(Uri uri) {
        String seg = uri.getLastPathSegment();
        if (seg == null || seg.isEmpty()) return "SAF";
        int colon = seg.lastIndexOf(':');
        String tail = colon >= 0 ? seg.substring(colon + 1) : seg;
        int slash = tail.lastIndexOf('/');
        String name = slash >= 0 ? tail.substring(slash + 1) : tail;
        return name.isEmpty() ? seg : name;
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        File root = Ajustes.carpetaDatos(this);
        if (req == REQ_PICK_TREE) {
            try {
                final int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                getContentResolver().takePersistableUriPermission(uri, flags);
                String name = nombreCarpetaLegible(uri);
                Ajustes.setSyncTree(this, uri.toString(), name);
                construirBotones();
                enfocarActual();
                estado.setText(Idioma.t(this, "Carpeta configurada:") + " " + name);
            } catch (Throwable t) {
                estado.setText(Idioma.t(this, "Sin permisos en la carpeta. Vuelve a elegirla."));
            }
        } else if (req == REQ_EXPORT) {
            try (OutputStream os = getContentResolver().openOutputStream(uri);
                 ZipOutputStream zos = new ZipOutputStream(os)) {
                int[] count = { 0 };
                addDirToZip(root, root, zos, count);
                estado.setText(count[0] > 0
                        ? Idioma.t(this, "Copia guardada correctamente.") + " (" + count[0] + ")"
                        : Idioma.t(this, "No se encontraron partidas en el almacenamiento de la app."));
            } catch (Throwable t) {
                estado.setText(Idioma.t(this, "Error al guardar la copia."));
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
                estado.setText(Idioma.t(this, "Copia cargada correctamente.") + " (" + count + ")");
            } catch (Throwable t) {
                estado.setText(Idioma.t(this, "Error al cargar la copia."));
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
