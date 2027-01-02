package es.kbretro.mardestrella.patcher;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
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
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** App parcheadora BYO de Mardestrella (parchea Sea of Stars directamente en Android, sin PC). */
public class PatcherActivity extends Activity {
    private static final String VERSION = "1.0.40";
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
    private ScrollView scrollView;
    private TextView txtEstado, txtDetalle, txtEspacio;
    private ProgressBar progressBar;
    private Button btnInstalled, btnPick, btnInstall, btnExport, btnClean;
    private Button[] allButtons;
    private int focusedIdx = 0;
    private long ultimoStickMs = 0L;
    private long ultimoMovMs = 0L;
    private volatile boolean trabajando = false;
    private boolean pendienteInstalar = false;

    private File carpetaPatched() {
        return ApkFileProvider.patchedDir(this);
    }

    private File archivoPatched() {
        return new File(carpetaPatched(), "Mardestrella-v" + VERSION + ".apk");
    }

    private void limpiarCachesViejas() {
        try {
            File current = archivoPatched();
            File[] files = carpetaPatched().listFiles();
            if (files == null) return;
            for (File f : files) {
                String n = f.getName();
                if (n.startsWith("Mardestrella-") && n.endsWith(".apk") && !n.equals(current.getName())) {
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

    private boolean esUnoAUno() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int a = Math.max(dm.widthPixels, dm.heightPixels);
        int b = Math.max(1, Math.min(dm.widthPixels, dm.heightPixels));
        return ((float) a / b) < 1.15f;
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

        boolean es11 = esUnoAUno();
        boolean cuad = esCuadrada();

        FrameLayout raiz = new FrameLayout(this);
        raiz.setBackgroundColor(Color.rgb(10, 15, 30));

        ImageView fondo = new ImageView(this);
        fondo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bg = assetBmp(cuad ? "fondo_cuadrado.jpg" : "fondo_panoramico.jpg");
        if (bg != null) fondo.setImageBitmap(bg);
        fondo.setAlpha(0.42f);
        raiz.addView(fondo, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setClipChildren(true);
        panel.setClipToPadding(true);
        Bitmap bmpPanel = assetBmp(cuad ? "marco_panel_43.png" : "marco_panel_169.png");
        if (bmpPanel != null) {
            panel.setBackground(cuad
                    ? new SolsticePanelDrawable(bmpPanel, true, 156, 156, 96, 99, dp(es11 ? 18 : 20))
                    : new SolsticePanelDrawable(bmpPanel, false, 154, 104, 54, 52, dp(19)));
        } else {
            GradientDrawable g = new GradientDrawable();
            g.setColor(Color.argb(232, 12, 19, 38));
            g.setCornerRadius(dp(12));
            g.setStroke(dp(2), GOLD);
            panel.setBackground(g);
        }
        int padH = dp(es11 ? 22 : 26);
        int padV = dp(es11 ? 18 : 20);
        panel.setPadding(padH, padV, padH, padV);

        // Header vertical totalmente centrado dentro del área segura del marco
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER_HORIZONTAL);

        Bitmap ic = assetBmp("icono_jugar.png");
        if (ic != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(ic);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int icSz = dp(es11 ? 24 : (cuad ? 28 : 32));
            LinearLayout.LayoutParams lip = new LinearLayout.LayoutParams(icSz, icSz);
            lip.gravity = Gravity.CENTER_HORIZONTAL;
            lip.bottomMargin = dp(2);
            header.addView(iv, lip);
        }

        TextView h1 = makeCenteredText("MARDESTRELLA PATCHER v" + VERSION, es11 ? 14f : (cuad ? 15.5f : 16.5f), GOLD, true);
        h1.setShadowLayer(6, 0, 1, Color.BLACK);
        header.addView(h1, new LinearLayout.LayoutParams(-1, -2));

        TextView sub = makeCenteredText("Sea of Stars · 4:3 / 1:1 Real + Lanzador + Menú Rápido (BYO)", es11 ? 9.8f : 10.5f, CYAN, false);
        LinearLayout.LayoutParams lpsub = new LinearLayout.LayoutParams(-1, -2);
        lpsub.topMargin = dp(2);
        header.addView(sub, lpsub);
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));

        scrollView = new ScrollView(this);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scrollView.setFillViewport(false);
        scrollView.setFocusable(false);
        scrollView.setClipChildren(true);
        scrollView.setClipToPadding(true);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(dp(12), dp(4), dp(12), dp(6));
        scrollView.addView(body, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        LinearLayout.LayoutParams lpscroll = new LinearLayout.LayoutParams(-1, 0, 1f);
        lpscroll.topMargin = dp(4);
        lpscroll.bottomMargin = dp(4);
        panel.addView(scrollView, lpscroll);

        txtEstado = makeCenteredText("Listo para parchear tu copia legal de Sea of Stars (ARM64).", es11 ? 11.2f : 12f, TEXT, true);
        body.addView(txtEstado, new LinearLayout.LayoutParams(-1, -2));

        txtDetalle = makeCenteredText("Limpia mods de terceros, extrae la música del título del APK e instala Mardestrella. Si ya tienes la versión original instalada, desinstálala antes si Android avisa de firma distinta.", es11 ? 9.6f : 10.2f, MUTED, false);
        LinearLayout.LayoutParams lpd = new LinearLayout.LayoutParams(-1, -2);
        lpd.topMargin = dp(2);
        lpd.bottomMargin = dp(5);
        body.addView(txtDetalle, lpd);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpp = new LinearLayout.LayoutParams(-1, dp(8));
        lpp.bottomMargin = dp(6);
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

        allButtons = new Button[] { btnInstalled, btnPick, btnInstall, btnExport, btnClean };

        txtEspacio = makeCenteredText("", es11 ? 9.8f : 10.5f, TEXT, false);
        txtEspacio.setPadding(dp(20), dp(6), dp(20), dp(6));
        txtEspacio.setShadowLayer(3, 0, 1, Color.BLACK);
        Bitmap bmpBar = assetBmp("marco_barra_43.png");
        if (bmpBar != null) {
            txtEspacio.setBackground(new SolsticeCapDrawable(bmpBar, 78, 0.10f, 0.10f, false));
        } else {
            GradientDrawable g = new GradientDrawable();
            g.setColor(Color.argb(216, 12, 18, 36));
            g.setCornerRadius(dp(8));
            g.setStroke(dp(1), GOLD);
            txtEspacio.setBackground(g);
        }
        panel.addView(txtEspacio, new LinearLayout.LayoutParams(-1, -2));

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int pw, ph;
        if (es11) {
            pw = Math.round(dm.widthPixels * 0.94f);
            ph = Math.round(dm.heightPixels * 0.93f);
        } else if (cuad) {
            pw = Math.min(dp(580), Math.round(dm.widthPixels * 0.93f));
            ph = Math.round(dm.heightPixels * 0.92f);
        } else {
            pw = Math.min(dp(740), Math.round(dm.widthPixels * 0.88f));
            ph = Math.min(dp(500), Math.round(dm.heightPixels * 0.92f));
        }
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
        lp.topMargin = dp(2.5f);
        lp.bottomMargin = dp(2.5f);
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

    private void marcarBotonEnfocado(View v, boolean focused) {
        if (v == null) return;
        Drawable bg = v.getBackground();
        if (bg instanceof SolsticeCapDrawable) {
            ((SolsticeCapDrawable) bg).setFocused(focused);
        }
        v.animate().scaleX(focused ? 1.015f : 1f).scaleY(focused ? 1.015f : 1f).setDuration(90).start();
    }

    private Button makeButton(String s, boolean accent) {
        boolean cuad = esCuadrada();
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, esUnoAUno() ? 11.5f : (cuad ? 12f : 12.5f));
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(accent ? GOLD : TEXT);
        b.setShadowLayer(4, 0, 1, Color.argb(210, 0, 0, 0));
        b.setGravity(Gravity.CENTER);
        b.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        b.setIncludeFontPadding(false);
        int bh = dp(esUnoAUno() ? 34 : (cuad ? 36 : 38));
        b.setMinHeight(bh);
        b.setMinimumHeight(bh);
        b.setPadding(dp(20), dp(7), dp(20), dp(7));

        Bitmap bm = assetBmp(cuad ? "marco_fila_43.png" : "marco_fila_169.png");
        if (bm != null) {
            b.setBackground(new SolsticeCapDrawable(bm, cuad ? 54 : 48, 0.14f, 0.14f, true));
        } else {
            GradientDrawable g = new GradientDrawable();
            g.setColor(Color.rgb(22, 34, 62));
            g.setCornerRadius(dp(8));
            g.setStroke(dp(1), accent ? GOLD : CYAN);
            b.setBackground(g);
        }
        b.setFocusable(true);
        b.setFocusableInTouchMode(false);
        b.setOnFocusChangeListener((v, has) -> {
            marcarBotonEnfocado(v, has);
            if (has) {
                List<Button> vis = botonesActivos();
                int idx = vis.indexOf(v);
                if (idx >= 0) focusedIdx = idx;
            }
        });
        return b;
    }

    private List<Button> botonesActivos() {
        List<Button> list = new ArrayList<>();
        if (allButtons == null) return list;
        for (Button b : allButtons) {
            if (b != null && b.getVisibility() == View.VISIBLE && b.isEnabled()) {
                list.add(b);
            }
        }
        return list;
    }

    private void enfocarBoton(int idx) {
        List<Button> vis = botonesActivos();
        if (vis.isEmpty()) return;
        focusedIdx = ((idx % vis.size()) + vis.size()) % vis.size();
        for (Button b : allButtons) {
            if (b != null) marcarBotonEnfocado(b, false);
        }
        Button sel = vis.get(focusedIdx);
        marcarBotonEnfocado(sel, true);
        sel.requestFocus();
        if (scrollView != null) {
            scrollView.post(() -> {
                int y = sel.getTop() - (scrollView.getHeight() - sel.getHeight()) / 2;
                scrollView.smoothScrollTo(0, Math.max(0, y));
            });
        }
    }

    private void moverFoco(int delta) {
        List<Button> vis = botonesActivos();
        if (vis.isEmpty()) return;
        enfocarBoton(focusedIdx + delta);
    }

    private String findInstalledSingleApk() {
        try {
            ApplicationInfo ai = getPackageManager().getApplicationInfo(TARGET_PKG, 0);
            if (ai.splitSourceDirs != null && ai.splitSourceDirs.length > 0) return null;
            if (ai.sourceDir != null && new File(ai.sourceDir).isFile()) return ai.sourceDir;
        } catch (PackageManager.NameNotFoundException ignored) {}
        return null;
    }

    private String detectarVersionApk(String path) {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageArchiveInfo(path, 0);
            if (pi != null && pi.versionName != null) return pi.versionName;
        } catch (Throwable ignored) {}
        return "";
    }

    private String detectarVersionInstalada() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(TARGET_PKG, 0);
            if (pi != null && pi.versionName != null) return pi.versionName;
        } catch (Throwable ignored) {}
        return "";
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
        String appTxt;
        if (hasInstalled) {
            String ver = detectarVersionInstalada();
            appTxt = ver.isEmpty() ? "Sea of Stars detectado" : ("Sea of Stars v" + ver + " detectado");
        } else {
            appTxt = "Selecciona tu .apk";
        }
        if (hasPatched) {
            double mb = archivoPatched().length() / (1024.0 * 1024.0);
            appTxt = String.format(Locale.US, "APK listo (%.0f MB)", mb);
        }
        txtEspacio.setText(appTxt + "  ·  " + freeTxt + "  ·  @Cerebrosolido");

        if (!trabajando) {
            List<Button> vis = botonesActivos();
            int targetIdx = 0;
            if (hasPatched) {
                int i = vis.indexOf(btnInstall);
                if (i >= 0) targetIdx = i;
            } else if (hasInstalled) {
                int i = vis.indexOf(btnInstalled);
                if (i >= 0) targetIdx = i;
            } else {
                int i = vis.indexOf(btnPick);
                if (i >= 0) targetIdx = i;
            }
            enfocarBoton(targetIdx);
        } else {
            for (Button b : allButtons) {
                if (b != null) marcarBotonEnfocado(b, false);
            }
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

                final String baseVer = detectarVersionApk(inputFile.getAbsolutePath());
                final StringBuilder det = new StringBuilder();
                if (!baseVer.isEmpty()) {
                    det.append("APK base v").append(baseVer).append(". ");
                }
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
                ui.post(() -> {
                    progressBar.setVisibility(View.GONE);
                    if (scrollView != null) scrollView.scrollTo(0, 0);
                    refrescarBotones();
                });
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
        File apk = archivoPatched();
        if (!apk.isFile()) {
            txtEstado.setText("No se encontró el APK parcheado para instalar.");
            return;
        }
        Uri uri = ApkFileProvider.uriForPatchedApk(apk);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.setClipData(ClipData.newRawUri("apk", uri));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            txtEstado.setText("Abriendo instalador de Android… (puede tardar unos segundos por el tamaño del APK)");
            startActivity(i);
        } catch (Throwable t) {
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Throwable t2) {
                txtEstado.setText("No se pudo abrir el instalador: " + t2.getMessage());
            }
        }
    }

    private void exportarPatched() {
        if (!archivoPatched().isFile()) return;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/vnd.android.package-archive");
        i.putExtra(Intent.EXTRA_TITLE, "Mardestrella-v" + VERSION + ".apk");
        startActivityForResult(i, REQ_EXPORT_APK);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_INSTALL_PERM) {
            if (pendienteInstalar && getPackageManager().canRequestPackageInstalls()) {
                pendienteInstalar = false;
                lanzarInstalador();
            }
        } else if (req == REQ_PICK_APK && res == RESULT_OK && data != null && data.getData() != null) {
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
                    ui.post(() -> {
                        progressBar.setVisibility(View.GONE);
                        if (scrollView != null) scrollView.scrollTo(0, 0);
                        refrescarBotones();
                    });
                }
            }).start();
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event == null) return super.dispatchKeyEvent(null);
        int kc = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean primer = event.getRepeatCount() == 0;

        if (kc == KeyEvent.KEYCODE_VOLUME_UP
                || kc == KeyEvent.KEYCODE_VOLUME_DOWN
                || kc == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return super.dispatchKeyEvent(event);
        }
        if (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_BUTTON_B) {
            if (down && primer) {
                if (!trabajando) finish();
            }
            return true;
        }
        if (trabajando) return true;

        long now = SystemClock.uptimeMillis();
        if (kc == KeyEvent.KEYCODE_DPAD_UP || kc == KeyEvent.KEYCODE_W) {
            if (down && (primer || now - ultimoMovMs >= 170L)) {
                ultimoMovMs = now;
                moverFoco(-1);
            }
            return true;
        }
        if (kc == KeyEvent.KEYCODE_DPAD_DOWN || kc == KeyEvent.KEYCODE_S) {
            if (down && (primer || now - ultimoMovMs >= 170L)) {
                ultimoMovMs = now;
                moverFoco(1);
            }
            return true;
        }
        if (kc == KeyEvent.KEYCODE_BUTTON_A
                || kc == KeyEvent.KEYCODE_DPAD_CENTER
                || kc == KeyEvent.KEYCODE_ENTER
                || kc == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (down && primer) {
                List<Button> vis = botonesActivos();
                if (!vis.isEmpty()) {
                    vis.get(Math.max(0, Math.min(vis.size() - 1, focusedIdx))).performClick();
                }
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (event != null && !trabajando) {
            int src = event.getSource();
            boolean esMando = (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    || (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD;
            if (esMando) {
                float y = Math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_Y)) > Math.abs(event.getAxisValue(MotionEvent.AXIS_Y))
                        ? event.getAxisValue(MotionEvent.AXIS_HAT_Y) : event.getAxisValue(MotionEvent.AXIS_Y);
                long now = SystemClock.uptimeMillis();
                if (Math.abs(y) > 0.55f && now - ultimoStickMs >= 190L) {
                    ultimoStickMs = now;
                    moverFoco(y > 0f ? 1 : -1);
                } else if (Math.abs(y) < 0.25f) {
                    ultimoStickMs = 0L;
                }
                return true;
            }
        }
        return super.dispatchGenericMotionEvent(event);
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

    /** Panel 9-slice mejorado sin deformación (mismo algoritmo que Estilo.PanelDrawable). */
    private static final class SolsticePanelDrawable extends Drawable {
        private final Bitmap bmp;
        private final boolean mode43;
        private final int sx, sy, gx, gy;
        private final float borderPx;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect src = new Rect();
        private final RectF dst = new RectF();

        SolsticePanelDrawable(Bitmap bmp, boolean mode43, int sx, int sy, int gx, int gy, float borderPx) {
            this.bmp = bmp;
            this.mode43 = mode43;
            this.sx = sx;
            this.sy = sy;
            this.gx = gx;
            this.gy = gy;
            this.borderPx = borderPx;
        }

        private void piece(Canvas c, int l, int t, int r, int b, float dl, float dt, float dr, float db) {
            if (r <= l || b <= t || dr <= dl || db <= dt) return;
            src.set(l, t, r, b);
            dst.set(dl, dt, dr, db);
            c.drawBitmap(bmp, src, dst, p);
        }

        private void tileH(Canvas c, int srcL, int srcT, int srcR, int srcB, float dl, float dt, float dr, float db, float esc) {
            float span = dr - dl;
            int sw = srcR - srcL;
            if (span <= 0.5f || sw <= 0) return;
            int n = Math.max(1, Math.round(span / (sw * esc)));
            for (int i = 0; i < n; i++) {
                float x0 = dl + span * i / n;
                float x1 = dl + span * (i + 1) / n;
                piece(c, srcL, srcT, srcR, srcB, x0, dt, x1, db);
            }
        }

        private void tileV(Canvas c, int srcL, int srcT, int srcR, int srcB, float dl, float dt, float dr, float db, float esc) {
            float span = db - dt;
            int sh = srcB - srcT;
            if (span <= 0.5f || sh <= 0) return;
            int n = Math.max(1, Math.round(span / (sh * esc)));
            for (int i = 0; i < n; i++) {
                float y0 = dt + span * i / n;
                float y1 = dt + span * (i + 1) / n;
                piece(c, srcL, srcT, srcR, srcB, dl, y0, dr, y1);
            }
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (bmp == null || bmp.isRecycled() || b.isEmpty()) return;
            int bw = bmp.getWidth(), bh = bmp.getHeight();
            float maxEsc = Math.min(b.width() / (float) (2 * sx), b.height() / (float) (2 * sy));
            float refG = mode43 ? 98f : 53f;
            float esc = Math.min(borderPx / refG, maxEsc);
            float kw = sx * esc, kh = sy * esc, mx = gx * esc, my = gy * esc;
            int l = b.left, t = b.top, r = b.right, bt = b.bottom;

            piece(c, gx, gy, bw - gx, bh - gy, l + mx, t + my, r - mx, bt - my);

            float spanX = (r - kw) - (l + kw);
            float spanY = (bt - kh) - (t + kh);
            if (mode43) {
                int pL = 0, pR = 0;
                if (spanX >= 476f * esc + 24f) {
                    pL = 320; pR = 796;
                } else if (spanX >= 132f * esc + 16f) {
                    pL = 492; pR = 624;
                }
                if (pR > pL) {
                    float pw = (pR - pL) * esc;
                    float pl = l + kw + (spanX - pw) * 0.5f;
                    float pr = pl + pw;
                    tileH(c, 160, 0, 316, gy, l + kw, t, pl, t + my, esc);
                    piece(c, pL, 0, pR, gy, pl, t, pr, t + my);
                    tileH(c, 800, 0, 956, gy, pr, t, r - kw, t + my, esc);

                    tileH(c, 160, bh - gy, 316, bh, l + kw, bt - my, pl, bt, esc);
                    piece(c, pL, bh - gy, pR, bh, pl, bt - my, pr, bt);
                    tileH(c, 800, bh - gy, 956, bh, pr, bt - my, r - kw, bt, esc);
                } else {
                    tileH(c, 160, 0, 316, gy, l + kw, t, r - kw, t + my, esc);
                    tileH(c, 160, bh - gy, 316, bh, l + kw, bt - my, r - kw, bt, esc);
                }

                int pT = 0, pB = 0;
                if (spanY >= 420f * esc + 24f) {
                    pT = 396; pB = 816;
                } else if (spanY >= 130f * esc + 16f) {
                    pT = 520; pB = 650;
                }
                if (pB > pT) {
                    float ph = (pB - pT) * esc;
                    float pt = t + kh + (spanY - ph) * 0.5f;
                    float pb = pt + ph;
                    tileV(c, 0, 160, gx, 390, l, t + kh, l + mx, pt, esc);
                    piece(c, 0, pT, gx, pB, l, pt, l + mx, pb);
                    tileV(c, 0, 822, gx, 998, l, pb, l + mx, bt - kh, esc);

                    tileV(c, bw - gx, 160, bw, 390, r - mx, t + kh, r, pt, esc);
                    piece(c, bw - gx, pT, bw, pB, r - mx, pt, r, pb);
                    tileV(c, bw - gx, 822, bw, 998, r - mx, pb, r, bt - kh, esc);
                } else {
                    tileV(c, 0, 160, gx, 390, l, t + kh, l + mx, bt - kh, esc);
                    tileV(c, bw - gx, 160, bw, 390, r - mx, t + kh, r, bt - kh, esc);
                }
            } else {
                tileH(c, 280, 0, 640, gy, l + kw, t, r - kw, t + my, esc);
                tileH(c, 280, bh - gy, 640, bh, l + kw, bt - my, r - kw, bt, esc);
                tileV(c, 0, 116, gx, 326, l, t + kh, l + mx, bt - kh, esc);
                tileV(c, bw - gx, 116, bw, 326, r - mx, t + kh, r, bt - kh, esc);
            }

            piece(c, 0, 0, sx, sy, l, t, l + kw, t + kh);
            piece(c, bw - sx, 0, bw, sy, r - kw, t, r, t + kh);
            piece(c, 0, bh - sy, sx, bh, l, bt - kh, l + kw, bt);
            piece(c, bw - sx, bh - sy, bw, bh, r - kw, bt - kh, r, bt);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Filas y barras biseladas con extremos a escala proporcional y halo lunar/dorado al enfocar. */
    private final class SolsticeCapDrawable extends Drawable {
        private final Bitmap bmp;
        private final int cap;
        private final float chamferXRatio, chamferYRatio, inset;
        private final boolean allowHalo;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint haloOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloMid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloCore = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect src = new Rect();
        private final RectF dst = new RectF();
        private final Path path = new Path();
        private boolean focused;

        SolsticeCapDrawable(Bitmap bmp, int cap, float chamferXRatio, float chamferYRatio, boolean allowHalo) {
            this.bmp = bmp;
            this.cap = cap;
            this.chamferXRatio = chamferXRatio;
            this.chamferYRatio = chamferYRatio;
            this.allowHalo = allowHalo;
            this.inset = Math.max(1f, dp(1.5f));

            haloOuter.setStyle(Paint.Style.STROKE);
            haloOuter.setStrokeJoin(Paint.Join.ROUND);
            haloOuter.setStrokeWidth(dp(5.0f));
            haloOuter.setColor(Color.argb(95, 110, 212, 255));

            haloMid.setStyle(Paint.Style.STROKE);
            haloMid.setStrokeJoin(Paint.Join.ROUND);
            haloMid.setStrokeWidth(dp(2.8f));
            haloMid.setColor(Color.argb(185, 246, 214, 126));

            haloCore.setStyle(Paint.Style.STROKE);
            haloCore.setStrokeJoin(Paint.Join.ROUND);
            haloCore.setStrokeWidth(dp(1.4f));
            haloCore.setColor(Color.rgb(255, 244, 198));
        }

        void setFocused(boolean v) {
            if (focused != v) {
                focused = v;
                invalidateSelf();
            }
        }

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
            float w = Math.min(cap * (b.height() / (float) bmp.getHeight()), b.width() * 0.34f);
            if (b.left + w < b.right - w) {
                slice(c, cap, bw - cap, b.left + w, b.right - w);
            }
            slice(c, 0, cap, b.left, b.left + w);
            slice(c, bw - cap, bw, b.right - w, b.right);

            if (allowHalo && focused) {
                float l = b.left + inset, t = b.top + inset, r = b.right - inset, bt = b.bottom - inset;
                if (r > l && bt > t) {
                    float h = bt - t;
                    float cx = Math.min(chamferXRatio * h, (r - l) * 0.45f);
                    float cy = Math.min(chamferYRatio * h, h * 0.45f);
                    path.reset();
                    path.moveTo(l + cx, t);
                    path.lineTo(r - cx, t);
                    path.lineTo(r, t + cy);
                    path.lineTo(r, bt - cy);
                    path.lineTo(r - cx, bt);
                    path.lineTo(l + cx, bt);
                    path.lineTo(l, bt - cy);
                    path.lineTo(l, t + cy);
                    path.close();
                    c.drawPath(path, haloOuter);
                    c.drawPath(path, haloMid);
                    c.drawPath(path, haloCore);
                }
            }
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
