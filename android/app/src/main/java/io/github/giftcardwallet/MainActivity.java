package io.github.giftcardwallet;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;

public final class MainActivity extends Activity {
    private static final String APP_HOST = "appassets.androidplatform.net";
    private static final String APP_ORIGIN = "https://" + APP_HOST;
    private static final String HOME = APP_ORIGIN + "/assets/index.html";
    private static final String PORTAL_URL = "https://www.getmybalance.com/";
    private static final int PICK_FILE = 1;
    private static final int SAVE_FILE = 2;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView wallet;
    private ValueCallback<Uri[]> fileResult;
    private File cameraPhoto;
    private String backup;
    private String portalScript;
    private BalanceLookup active;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        wallet = new WebView(this);
        configure(wallet);
        wallet.getSettings().setDomStorageEnabled(true);
        WebViewAssetLoader assets = new WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
            .build();
        wallet.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return assets.shouldInterceptRequest(request.getUrl());
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (!request.isForMainFrame()) return true;
                Uri uri = request.getUrl();
                if (httpsHost(uri, APP_HOST)) return false;
                if (onIssuer(uri) || httpsHost(uri, "www.ilmiosaldo.it")) openExternal(uri);
                return true;
            }
        });
        wallet.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                                        FileChooserParams params) {
                chooseFile(callback, params);
                return true;
            }
        });
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(wallet, "NativeWallet",
                Collections.singleton(APP_ORIGIN), (view, message, origin, mainFrame, reply) -> {
                    if (mainFrame && httpsHost(origin, APP_HOST) && HOME.equals(view.getUrl())) {
                        receive(message.getData(), reply);
                    }
                });
        } else {
            toast("Aggiorna Android System WebView per la verifica automatica.");
        }
        try {
            portalScript = readAsset("portal.js");
        } catch (IOException error) {
            toast("Controllo saldo non disponibile.");
        }
        pruneOldPhotos();
        setContentView(wallet);
        wallet.loadUrl(HOME);
    }

    private static void configure(WebView view) {
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSaveFormData(false);
        view.setImportantForAutofill(WebView.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    }

    private static boolean httpsHost(Uri uri, String host) {
        return uri != null && "https".equals(uri.getScheme()) && host.equals(uri.getHost())
            && (uri.getPort() == -1 || uri.getPort() == 443) && uri.getUserInfo() == null;
    }

    private static boolean onIssuer(Uri uri) {
        return httpsHost(uri, "www.getmybalance.com") || httpsHost(uri, "getmybalance.com");
    }

    private void receive(String data, JavaScriptReplyProxy reply) {
        if (data == null) return;
        try {
            JSONObject message = new JSONObject(data);
            switch (message.optString("action")) {
                case "lookup":
                    String number = message.optString("number");
                    String code = message.optString("code");
                    if (active == null && portalScript != null
                            && number.matches("[0-9]{16}") && code.matches("[0-9]{6}")) {
                        active = new BalanceLookup(number, code, reply);
                        active.open();
                    } else {
                        respond(reply, null, "Apri una sola verifica alla volta e controlla i dati della carta.");
                    }
                    break;
                case "backup":
                    saveBackup(message.optString("data"));
                    break;
                default:
                    break;
            }
        } catch (JSONException ignored) {
            respond(reply, null, "Richiesta non valida.");
        }
    }

    private static void respond(JavaScriptReplyProxy reply, String amount, String message) {
        try {
            JSONObject result = new JSONObject();
            result.put("amount", amount);
            result.put("message", message);
            reply.postMessage(result.toString());
        } catch (JSONException ignored) {
            // Fixed keys and strings are valid JSON.
        }
    }

    private final class BalanceLookup {
        private final JavaScriptReplyProxy reply;
        private final Dialog dialog = new Dialog(MainActivity.this, android.R.style.Theme_Material_Light_NoActionBar);
        private final WebView view = new WebView(MainActivity.this);
        private final TextView status = new TextView(MainActivity.this);
        private String number;
        private String code;
        private boolean attempted;
        private boolean submitted;
        private boolean finished;
        private int polls;

        BalanceLookup(String number, String code, JavaScriptReplyProxy reply) {
            this.number = number;
            this.code = code;
            this.reply = reply;
        }

        void open() {
            configure(view);
            view.getSettings().setAllowContentAccess(false);
            view.getSettings().setDomStorageEnabled(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(view, false);
            view.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView page, WebResourceRequest request) {
                    return request.isForMainFrame() && !onIssuer(request.getUrl());
                }

                @Override public void onPageFinished(WebView page, String url) {
                    if (finished || !onIssuer(Uri.parse(url))) return;
                    if (!attempted) submit();
                    else if (!submitted) startReading();
                }
            });
            LinearLayout content = new LinearLayout(MainActivity.this);
            content.setOrientation(LinearLayout.VERTICAL);
            Button close = new Button(MainActivity.this);
            close.setText("Torna al portafoglio");
            close.setOnClickListener(v -> finish(null, "Se hai letto il saldo sul sito, riportalo nel portafoglio."));
            status.setPadding(16, 8, 16, 8);
            status.setText("Apro il portale ufficiale Get My Balance…");
            content.addView(close);
            content.addView(status);
            content.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            dialog.setContentView(content);
            dialog.setOnDismissListener(ignored -> finish(null, "Verifica chiusa."));
            dialog.show();
            main.postDelayed(() -> {
                if (!finished && !attempted) {
                    number = code = null;
                    attempted = true;
                    status.setText("Il portale non ha risposto in tempo. Puoi continuare sul sito.");
                }
            }, 30000);
            view.loadUrl(PORTAL_URL);
        }

        private boolean atIssuer() {
            String address = view.getUrl();
            return address != null && onIssuer(Uri.parse(address));
        }

        private void submit() {
            if (!atIssuer() || number == null || code == null) return;
            attempted = true;
            String script = portalScript + ".fill(" + JSONObject.quote(number) + "," + JSONObject.quote(code) + ")";
            number = code = null;
            status.setText("Verifico la carta sul portale ufficiale…");
            view.evaluateJavascript(script, result -> {
                if (finished) return;
                String outcome = decoded(result);
                if ("submitted".equals(outcome)) {
                    startReading();
                } else {
                    status.setText("Completa la verifica sul portale. Poi torna al portafoglio.");
                }
            });
        }

        private void startReading() {
            if (submitted || finished) return;
            submitted = true;
            main.postDelayed(this::read, 650);
        }

        private void read() {
            if (finished) return;
            if (++polls > 45) {
                status.setText("Saldo non rilevato automaticamente. Se compare sul sito, puoi leggerlo qui.");
                return;
            }
            if (!atIssuer()) {
                main.postDelayed(this::read, 650);
                return;
            }
            view.evaluateJavascript(portalScript + ".readBalance()", result -> {
                if (finished) return;
                String amount = decoded(result);
                if (amount.matches("[0-9]{1,9}\\.[0-9]{2}")) finish(amount, "Saldo verificato.");
                else main.postDelayed(this::read, 650);
            });
        }

        private void finish(String amount, String message) {
            if (finished) return;
            finished = true;
            number = code = null;
            active = null;
            dialog.setOnDismissListener(null);
            dialog.dismiss();
            view.stopLoading();
            ViewGroup parent = (ViewGroup) view.getParent();
            if (parent != null) parent.removeView(view);
            view.destroy();
            respond(reply, amount, message);
        }
    }

    private static String decoded(String result) {
        if (result == null) return "";
        try {
            Object value = new JSONTokener(result).nextValue();
            return value instanceof String ? (String) value : "";
        } catch (JSONException ignored) {
            return "";
        }
    }

    private String readAsset(String name) throws IOException {
        try (InputStream source = getAssets().open(name); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int length; (length = source.read(buffer)) != -1; ) bytes.write(buffer, 0, length);
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void openExternal(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (android.content.ActivityNotFoundException ignored) {
            toast("Nessun browser disponibile.");
        }
    }

    private void chooseFile(ValueCallback<Uri[]> callback, WebChromeClient.FileChooserParams params) {
        if (fileResult != null) fileResult.onReceiveValue(null);
        fileResult = callback;
        boolean image = false;
        for (String type : params.getAcceptTypes()) image |= type.startsWith("image/");
        Intent picker = params.createIntent();
        if (image) {
            picker.setType("image/*");
            File dir = new File(getCacheDir(), "camera");
            if (dir.mkdirs() || dir.isDirectory()) {
                try {
                    cameraPhoto = File.createTempFile("gift-", ".jpg", dir);
                    Uri uri = photoUri(cameraPhoto);
                    Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                    camera.putExtra(MediaStore.EXTRA_OUTPUT, uri);
                    camera.setClipData(ClipData.newRawUri("Foto carta", uri));
                    camera.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    Intent chooser = Intent.createChooser(picker, "Fotografa la carta o scegli una foto");
                    chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{camera});
                    picker = chooser;
                } catch (IOException | IllegalArgumentException ignored) {
                    cameraPhoto = null;
                }
            }
        }
        try {
            startActivityForResult(picker, PICK_FILE);
        } catch (android.content.ActivityNotFoundException ignored) {
            callback.onReceiveValue(null);
            fileResult = null;
            toast("Selezione file non disponibile.");
        }
    }

    private Uri photoUri(File file) {
        return FileProvider.getUriForFile(this, getPackageName() + ".photos", file);
    }

    private void pruneOldPhotos() {
        File[] photos = new File(getCacheDir(), "camera").listFiles();
        if (photos == null) return;
        long olderThan = System.currentTimeMillis() - 300000;
        for (File file : photos) if (file.isFile() && file.lastModified() < olderThan) file.delete();
    }

    private void saveBackup(String data) {
        if (backup != null || data.isEmpty() || data.length() > 5_000_000) return;
        backup = data;
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        save.addCategory(Intent.CATEGORY_OPENABLE);
        save.setType("application/json");
        save.putExtra(Intent.EXTRA_TITLE, "gift-card-backup.json");
        try {
            startActivityForResult(save, SAVE_FILE);
        } catch (android.content.ActivityNotFoundException ignored) {
            backup = null;
            toast("Salvataggio del backup non disponibile.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_FILE) {
            File photo = cameraPhoto;
            cameraPhoto = null;
            Uri[] files = WebChromeClient.FileChooserParams.parseResult(result, data);
            if ((files == null || files.length == 0) && result == RESULT_OK && photo != null && photo.length() > 0) {
                files = new Uri[]{photoUri(photo)};
            }
            if (files != null) {
                ArrayList<Uri> content = new ArrayList<>();
                for (Uri file : files) if ("content".equals(file.getScheme())) content.add(file);
                files = content.isEmpty() ? null : content.toArray(new Uri[0]);
            }
            if (fileResult != null) fileResult.onReceiveValue(files);
            fileResult = null;
            if (photo != null) main.postDelayed(photo::delete, 60000);
        } else if (request == SAVE_FILE) {
            String dataToWrite = backup;
            backup = null;
            if (result != RESULT_OK || data == null || data.getData() == null || dataToWrite == null) return;
            try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                if (out == null) throw new IOException("Destination unavailable");
                out.write(dataToWrite.getBytes(StandardCharsets.UTF_8));
                toast("Backup salvato.");
            } catch (IOException | SecurityException ignored) {
                toast("Salvataggio del backup non riuscito.");
            }
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override protected void onDestroy() {
        if (active != null) active.finish(null, "Verifica chiusa.");
        if (fileResult != null) fileResult.onReceiveValue(null);
        main.removeCallbacksAndMessages(null);
        wallet.destroy();
        super.onDestroy();
    }
}
