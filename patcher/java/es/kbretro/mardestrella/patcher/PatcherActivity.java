package es.kbretro.mardestrella.patcher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** App parcheadora BYO de Mardestrella (parchea Sea of Stars directamente en Android, sin PC). */
public class PatcherActivity extends Activity {
    private static final String VERSION = "1.0.6";
    private static final String TARGET_PKG = "com.playdigious.seaofstars";
    private static final String PAYLOAD_DIR = "payload/";
    private static final int REQ_PICK_APK = 7001;
    private static final int REQ_EXPORT_APK = 7002;
    private static final int REQ_INSTALL_PERM = 7003;

    private static final int GOLD = Color.rgb(242, 193, 90);
    private static final int CYAN = Color.rgb(132, 226, 255);
    private static final int TEXT = Color.rgb(244, 241, 232);
    private static final int MUTED = Color.rgb(174, 188, 212);

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView txtEstado, txtDetalle, txtEspacio;
    private ProgressBar progressBar;
    private Button btnInstalled, btnPick, btnInstall, btnExport, btnClean;
    private volatile boolean trabajando = false;
    private boolean pendienteInstalar = false;

    private File carpetaPatched() {
        File ext = getExternalFilesDir(null);
        File root = (ext != null) ? ext : getFilesDir();
        File dir = new File(root, "patched");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private File archivoPatched() {
        return new File(carpetaPatched(), "Mardestrella-SeaOfStars-v" + VERSION + ".apk");
    }

    private void limpiarCachesViejas() {
        try {
            File current = archivoPatched();
            File[] files = carpetaPatched().listFiles();
            if (files == null) return;
            for (File f : files) {
                String n = f.getName();
                if (n.startsWith("Mardestrella-SeaOfStars") && n.endsWith(".apk") && !n.equals(current.getName())) {
                    f.delete();
                }
            }
        } catch (Throwable ignored) {}
    }

    private File archivoTempAligned() {
        return new File(carpetaPatched(), "tmp_aligned.apk");
    }

    private File archivoTempInput() {
        return new File(carpetaPatched(), "tmp_input.apk");
    }

    private boolean esCuadrada() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int a = Math.max(dm.widthPixels, dm.heightPixels);
        int b = Math.max(1, Math.min(dm.widthPixels, dm.heightPixels));
        return ((float) a / b) < 1.5f;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private Bitmap assetBmp(String rel) {
        try (InputStream is = getAssets().open(PAYLOAD_DIR + "mardestrella/" + rel)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            return BitmapFactory.decodeStream(is, null, o);
        } catch (Throwable t) {
            return null;
        }
    }

    private byte[] readAssetBytes(String rel) throws IOException {
        try (InputStream is = getAssets().open(PAYLOAD_DIR + rel);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        limpiarCachesViejas();

        FrameLayout raiz = new FrameLayout(this);
        raiz.setBackgroundColor(Color.rgb(10, 15, 30));

        ImageView fondo = new ImageView(this);
        fondo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bg = assetBmp(esCuadrada() ? "fondo_cuadrado.jpg" : "fondo_panoramico.jpg");
        if (bg != null) fondo.setImageBitmap(bg);
        fondo.setAlpha(0.42f);
        raiz.addView(fondo, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        boolean cuad = esCuadrada();
        Bitmap bmpPanel = assetBmp(cuad ? "marco_panel_43.png" : "marco_panel_169.png");
        if (bmpPanel != null) {
            panel.setBackground(cuad
                    ? new NineSlicePanel(bmpPanel, 156, 156, 94, 94, dp(42))
                    : new NineSlicePanel(bmpPanel, 168, 128, 62, 54, dp(44)));
        } else {
            GradientDrawable g = new GradientDrawable();
            g.setColor(Color.argb(232, 12, 19, 38));
            g.setCornerRadius(dp(12));
            g.setStroke(dp(2), GOLD);
            panel.setBackground(g);
        }
        int padH = dp(cuad ? 26 : 30);
        panel.setPadding(padH, dp(20), padH, dp(20));

        // Header vertical totalmente centrado (icono arriba, título y subtítulo a ancho completo)
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER_HORIZONTAL);

        Bitmap ic = assetBmp("icono_jugar.png");
        if (ic != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(ic);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams lip = new LinearLayout.LayoutParams(dp(42), dp(42));
            lip.gravity = Gravity.CENTER_HORIZONTAL;
            lip.bottomMargin = dp(4);
            header.addView(iv, lip);
        }

        TextView h1 = makeCenteredText("MARDESTRELLA PATCHER v" + VERSION, 17.5f, GOLD, true);
        h1.setShadowLayer(6, 0, 1, Color.BLACK);
        header.addView(h1, new LinearLayout.LayoutParams(-1, -2));

        TextView sub = makeCenteredText("Sea of Stars · 4:3 Real + Lanzador + Menú Rápido (BYO)", 11.5f, CYAN, false);
        LinearLayout.LayoutParams lpsub = new LinearLayout.LayoutParams(-1, -2);
        lpsub.topMargin = dp(2);
        header.addView(sub, lpsub);
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER);
        body.setPadding(dp(8), dp(6), dp(8), dp(6));
        scroll.addView(body, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        LinearLayout.LayoutParams lpscroll = new LinearLayout.LayoutParams(-1, 0, 1f);
        lpscroll.topMargin = dp(4);
        lpscroll.bottomMargin = dp(4);
        panel.addView(scroll, lpscroll);

        txtEstado = makeCenteredText("Listo para parchear tu copia legal de Sea of Stars (ARM64).", 13f, TEXT, true);
        body.addView(txtEstado, new LinearLayout.LayoutParams(-1, -2));

        txtDetalle = makeCenteredText("Limpia mods de terceros, extrae la música del título del APK e instala Mardestrella. Si ya tienes la versión original instalada, desinstálala antes si Android avisa de firma distinta.", 11f, MUTED, false);
        LinearLayout.LayoutParams lpd = new LinearLayout.LayoutParams(-1, -2);
        lpd.topMargin = dp(4);
        lpd.bottomMargin = dp(8);
        body.addView(txtDetalle, lpd);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpp = new LinearLayout.LayoutParams(-1, dp(10));
        lpp.bottomMargin = dp(10);
        body.addView(progressBar, lpp);

        btnInstalled = makeButton("⚡ Parchear Sea of Stars instalado", true);
        btnInstalled.setOnClickListener(v -> iniciarDesdeInstalado());
        addBtn(body, btnInstalled);

        btnPick = makeButton("📁 Seleccionar APK de Sea of Stars (.apk)", false);
        btnPick.setOnClickListener(v -> abrirSelectorApk());
        addBtn(body, btnPick);

        btnInstall = makeButton("📦 Instalar Mardestrella", true);
        btnInstall.setOnClickListener(v -> instalarPatched());
        addBtn(body, btnInstall);

        btnExport = makeButton("💾 Guardar copia del APK parcheado", false);
        btnExport.setOnClickListener(v -> exportarPatched());
        addBtn(body, btnExport);

        btnClean = makeButton("🗑 Borrar APK temporal (liberar ~3 GB)", false);
        btnClean.setOnClickListener(v -> {
            if (trabajando) return;
            archivoPatched().delete();
            archivoTempAligned().delete();
            archivoTempInput().delete();
            txtEstado.setText("Temporales eliminados.");
            refrescarBotones();
        });
        addBtn(body, btnClean);

        txtEspacio = makeCenteredText("", 11f, MUTED, false);
        txtEspacio.setPadding(dp(18), dp(7), dp(18), dp(7));
        Bitmap bmpBar = assetBmp(cuad ? "marco_barra_43.png" : "marco_barra_169.png");
        if (bmpBar != null) {
            txtEspacio.setBackground(new CapDrawable(bmpBar, cuad ? 76 : 160));
        }
        panel.addView(txtEspacio, new LinearLayout.LayoutParams(-1, -2));

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int pw = Math.min(dp(cuad ? 520 : 720), Math.round(dm.widthPixels * (cuad ? 0.90f : 0.84f)));
        int ph = Math.min(dp(cuad ? 460 : 448), Math.round(dm.heightPixels * 0.90f));
        raiz.addView(panel, new FrameLayout.LayoutParams(pw, ph, Gravity.CENTER));
        setContentView(raiz);
        pantallaCompleta();
        refrescarBotones();
    }

    @Override protected void onResume() {
        super.onResume();
        pantallaCompleta();
        refrescarBotones();
        if (pendienteInstalar && getPackageManager().canRequestPackageInstalls()) {
            pendienteInstalar = false;
            lanzarInstalador();
        }
    }

    private void addBtn(LinearLayout parent, Button b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(4);
        parent.addView(b, lp);
    }

    private TextView makeCenteredText(String s, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    private Button makeButton(String s, boolean accent) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(accent ? Color.rgb(16, 22, 38) : TEXT);
        b.setGravity(Gravity.CENTER);
        b.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        b.setIncludeFontPadding(false);
        b.setMinHeight(dp(42));
        b.setMinimumHeight(dp(42));
        b.setPadding(dp(22), dp(10), dp(22), dp(10));
        if (accent) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(GOLD);
            g.setCornerRadius(dp(8));
            g.setStroke(dp(1.5f), Color.rgb(255, 240, 186));
            b.setBackground(g);
        } else {
            Bitmap bm = assetBmp(esCuadrada() ? "marco_fila_43.png" : "marco_fila_169.png");
            if (bm != null) b.setBackground(new CapDrawable(bm, esCuadrada() ? 64 : 42));
            else {
                GradientDrawable g = new GradientDrawable();
                g.setColor(Color.rgb(22, 34, 62));
                g.setCornerRadius(dp(8));
                g.setStroke(dp(1), GOLD);
                b.setBackground(g);
            }
        }
        b.setFocusable(true);
        b.setOnFocusChangeListener((v, has) -> v.animate().scaleX(has ? 1.025f : 1f).scaleY(has ? 1.025f : 1f).setDuration(90).start());
        return b;
    }

    private String findInstalledSingleApk() {
        try {
            ApplicationInfo ai = getPackageManager().getApplicationInfo(TARGET_PKG, 0);
            if (ai.splitSourceDirs != null && ai.splitSourceDirs.length > 0) return null;
            if (ai.sourceDir != null && new File(ai.sourceDir).isFile()) return ai.sourceDir;
        } catch (PackageManager.NameNotFoundException ignored) {}
        return null;
    }

    private long espacioLibreBytes() {
        try {
            StatFs sf = new StatFs(carpetaPatched().getAbsolutePath());
            return sf.getAvailableBytes();
        } catch (Throwable t) {
            return -1L;
        }
    }

    private void refrescarBotones() {
        String installed = findInstalledSingleApk();
        boolean hasInstalled = installed != null;
        boolean hasPatched = archivoPatched().isFile() && archivoPatched().length() > 10_000_000L;

        btnInstalled.setVisibility(hasInstalled ? View.VISIBLE : View.GONE);
        btnInstalled.setEnabled(!trabajando && hasInstalled);
        btnPick.setEnabled(!trabajando);
        btnInstall.setVisibility(hasPatched ? View.VISIBLE : View.GONE);
        btnInstall.setEnabled(!trabajando && hasPatched);
        btnExport.setVisibility(hasPatched ? View.VISIBLE : View.GONE);
        btnExport.setEnabled(!trabajando && hasPatched);
        btnClean.setVisibility(hasPatched ? View.VISIBLE : View.GONE);
        btnClean.setEnabled(!trabajando && hasPatched);

        long free = espacioLibreBytes();
        String freeTxt = free >= 0 ? String.format(Locale.US, "%.1f GB libres", free / (1024.0 * 1024.0 * 1024.0)) : "Espacio desconocido";
        String appTxt = hasInstalled ? "Sea of Stars instalado detectado" : "Selecciona tu archivo .apk";
        if (hasPatched) {
            double mb = archivoPatched().length() / (1024.0 * 1024.0);
            appTxt = String.format(Locale.US, "APK listo (%.0f MB)", mb);
        }
        txtEspacio.setText(appTxt + "  ·  " + freeTxt + "  ·  @Cerebrosolido");

        if (!trabajando) {
            if (hasPatched) btnInstall.requestFocus();
            else if (hasInstalled) btnInstalled.requestFocus();
            else btnPick.requestFocus();
        }
    }

    private void abrirSelectorApk() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
                "application/vnd.android.package-archive",
                "application/octet-stream",
                "application/zip"
        });
        startActivityForResult(i, REQ_PICK_APK);
    }

    private void iniciarDesdeInstalado() {
        String path = findInstalledSingleApk();
        if (path == null) {
            txtEstado.setText("No se encontró un APK único de Sea of Stars instalado.");
            return;
        }
        ejecutarParcheo(new File(path), null);
    }

    private void ejecutarParcheo(File directInput, Uri safUri) {
        if (trabajando) return;
        long free = espacioLibreBytes();
        if (free > 0 && free < 3_500_000_000L) {
            txtEstado.setText("Espacio insuficiente: se necesitan al menos ~3,5 GB libres.");
            return;
        }
        trabajando = true;
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setProgress(0);
        refrescarBotones();

        new Thread(() -> {
            File tmpIn = archivoTempInput();
            File tmpAligned = archivoTempAligned();
            File outSigned = archivoPatched();
            try {
                File inputFile = directInput;
                if (inputFile == null) {
                    updateUi("Copiando APK seleccionado a caché temporal…", 2);
                    try (InputStream is = getContentResolver().openInputStream(safUri);
                         FileOutputStream fos = new FileOutputStream(tmpIn)) {
                        if (is == null) throw new IOException("No se pudo abrir el APK seleccionado");
                        byte[] buf = new byte[4 * 1024 * 1024];
                        int n;
                        while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                    }
                    inputFile = tmpIn;
                }

                ApkZipPatcher.PayloadSource payload = new ApkZipPatcher.PayloadSource() {
                    @Override public byte[] readBytes(String name) throws IOException {
                        return readAssetBytes(name);
                    }
                    @Override public List<String> listAssetFiles() throws IOException {
                        String[] arr = getAssets().list(PAYLOAD_DIR + "mardestrella");
                        if (arr == null) return Collections.emptyList();
                        List<String> list = Arrays.asList(arr);
                        Collections.sort(list);
                        return list;
                    }
                };

                ApkZipPatcher.PatchReport report = ApkZipPatcher.patch(inputFile, tmpAligned, payload, (stage, pct) -> updateUi(stage, pct));
                if (tmpIn.exists()) tmpIn.delete();

                updateUi("Firmando APK (esquema v2/v3)…", 92);
                byte[] p12 = readAssetBytes("mardestrella_sign.p12");
                ApkSignerRunner.sign(tmpAligned, outSigned, p12);
                tmpAligned.delete();

                final StringBuilder det = new StringBuilder();
                int totalMods = report.removedModFiles + report.removedManifestMods;
                if (totalMods > 0) {
                    det.append("Mods de terceros eliminados: ").append(totalMods).append(" (")
                            .append(report.removedModFiles).append(" archivos, ")
                            .append(report.removedManifestMods).append(" manifiesto). ");
                } else {
                    det.append("APK limpio (sin mods de terceros detectados). ");
                }
                if (report.bgmExtracted) {
                    det.append("Música del lanzador extraída: ").append(report.bgmSummary).append('.');
                } else {
                    det.append("Música del título: ").append(report.bgmSummary).append('.');
                }
                ui.post(() -> txtDetalle.setText(det.toString()));
                updateUi("¡Listo! APK parcheado y firmado correctamente.", 100);
            } catch (Throwable t) {
                tmpIn.delete();
                tmpAligned.delete();
                final String msg = "Error: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
                ui.post(() -> {
                    txtEstado.setText(msg);
                    txtDetalle.setText("Comprueba que el archivo sea un APK ARM64 completo de Sea of Stars y que tengas espacio suficiente.");
                });
            } finally {
                trabajando = false;
                ui.post(this::refrescarBotones);
            }
        }, "MardestrellaPatcher").start();
    }

    private void updateUi(String stage, int pct) {
        ui.post(() -> {
            txtEstado.setText(stage);
            progressBar.setProgress(pct);
        });
    }

    private void instalarPatched() {
        if (!archivoPatched().isFile()) return;
        if (!getPackageManager().canRequestPackageInstalls()) {
            pendienteInstalar = true;
            txtEstado.setText("Activa «Instalar apps desconocidas» para Mardestrella Patcher.");
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(i, REQ_INSTALL_PERM);
            return;
        }
        lanzarInstalador();
    }

    private void lanzarInstalador() {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(ApkFileProvider.uriForPatchedApk(), "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Throwable t) {
            txtEstado.setText("No se pudo abrir el instalador: " + t.getMessage());
        }
    }

    private void exportarPatched() {
        if (!archivoPatched().isFile()) return;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/vnd.android.package-archive");
        i.putExtra(Intent.EXTRA_TITLE, "Mardestrella-SeaOfStars-v" + VERSION + ".apk");
        startActivityForResult(i, REQ_EXPORT_APK);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK_APK && res == RESULT_OK && data != null && data.getData() != null) {
            ejecutarParcheo(null, data.getData());
        } else if (req == REQ_EXPORT_APK && res == RESULT_OK && data != null && data.getData() != null) {
            Uri dst = data.getData();
            trabajando = true;
            progressBar.setVisibility(View.VISIBLE);
            refrescarBotones();
            new Thread(() -> {
                try (InputStream is = new FileInputStream(archivoPatched());
                     OutputStream os = getContentResolver().openOutputStream(dst)) {
                    if (os == null) throw new IOException("No se pudo escribir el destino");
                    long total = archivoPatched().length();
                    long done = 0;
                    byte[] buf = new byte[4 * 1024 * 1024];
                    int n;
                    while ((n = is.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        done += n;
                        int pct = (int) ((done * 100L) / Math.max(1L, total));
                        updateUi("Exportando copia del APK…", pct);
                    }
                    updateUi("Copia guardada correctamente.", 100);
                } catch (Throwable t) {
                    updateUi("Error al exportar: " + t.getMessage(), 0);
                } finally {
                    trabajando = false;
                    ui.post(this::refrescarBotones);
                }
            }).start();
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && (event.getKeyCode() == KeyEvent.KEYCODE_BACK || event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B)) {
            if (trabajando) return true;
            finish();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void pantallaCompleta() {
        Window w = getWindow();
        if (w == null) return;
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ctrl = w.getInsetsController();
            if (ctrl != null) {
                ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
    }

    private static final class NineSlicePanel extends Drawable {
        private final Bitmap bmp;
        private final int sx, sy, gx, gy, d;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect src = new Rect();
        private final RectF dst = new RectF();

        NineSlicePanel(Bitmap bmp, int sx, int sy, int gx, int gy, int d) {
            this.bmp = bmp; this.sx = sx; this.sy = sy; this.gx = gx; this.gy = gy; this.d = d;
        }

        private void piece(Canvas c, int l, int t, int r, int b, float dl, float dt, float dr, float db) {
            if (r <= l || b <= t || dr <= dl || db <= dt) return;
            src.set(l, t, r, b); dst.set(dl, dt, dr, db);
            c.drawBitmap(bmp, src, dst, p);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (bmp == null || bmp.isRecycled() || b.isEmpty()) return;
            int bw = bmp.getWidth(), bh = bmp.getHeight();
            float maxEsc = Math.min(b.width() / (float) (2 * sx), b.height() / (float) (2 * sy));
            float esc = Math.min(d / (float) Math.max(sx, sy), maxEsc);
            float kw = sx * esc, kh = sy * esc, mx = gx * esc, my = gy * esc;
            int l = b.left, t = b.top, r = b.right, bt = b.bottom;
            piece(c, gx, gy, bw - gx, bh - gy, l + mx, t + my, r - mx, bt - my);
            piece(c, sx, 0, bw - sx, gy, l + kw, t, r - kw, t + my);
            piece(c, sx, bh - gy, bw - sx, bh, l + kw, bt - my, r - kw, bt);
            piece(c, 0, sy, gx, bh - sy, l, t + kh, l + mx, bt - kh);
            piece(c, bw - gx, sy, bw, bh - sy, r - mx, t + kh, r, bt - kh);
            piece(c, 0, 0, sx, sy, l, t, l + kw, t + kh);
            piece(c, bw - sx, 0, bw, sy, r - kw, t, r, t + kh);
            piece(c, 0, bh - sy, sx, bh, l, bt - kh, l + kw, bt);
            piece(c, bw - sx, bh - sy, bw, bh, r - kw, bt - kh, r, bt);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class CapDrawable extends Drawable {
        private final Bitmap bmp;
        private final int cap;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect src = new Rect();
        private final RectF dst = new RectF();

        CapDrawable(Bitmap bmp, int cap) { this.bmp = bmp; this.cap = cap; }

        private void slice(Canvas c, int l, int r, float dl, float dr) {
            Rect b = getBounds();
            src.set(l, 0, r, bmp.getHeight());
            dst.set(dl, b.top, dr, b.bottom);
            c.drawBitmap(bmp, src, dst, p);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (bmp == null || bmp.isRecycled() || b.isEmpty()) return;
            int bw = bmp.getWidth();
            float w = Math.min(cap * (b.height() / (float) bmp.getHeight()), b.width() / 2f);
            slice(c, cap, bw - cap, b.left + w, b.right - w);
            slice(c, 0, cap, b.left, b.left + w);
            slice(c, bw - cap, bw, b.right - w, b.right);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
