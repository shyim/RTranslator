package nie.translator.rtranslator.voice_translation._text_translation;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;

import com.googlecode.tesseract.android.ResultIterator;
import com.googlecode.tesseract.android.TessBaseAPI;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import nie.translator.rtranslator.tools.CustomLocale;

/**
 * On-device text recognition for a photo. The Tesseract language file is downloaded
 * once into app storage, then each line is returned with its position in the bitmap.
 */
public final class ImageTextRecognizer {
    private static final String TESSDATA_URL = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/";
    private static final int MAX_LINES = 25;
    private static final Map<String, String> TESS_CODES = tessCodes();

    public static final class TextLine {
        public final String text;
        public final Rect bounds;
        public String translation;

        TextLine(String text, Rect bounds) {
            this.text = text;
            this.bounds = bounds;
        }
    }

    public interface Listener {
        void onStatus(String message);
        void onRecognized(List<TextLine> lines);
        void onError(String message);
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile int generation;

    public ImageTextRecognizer(Context context) {
        this.context = context.getApplicationContext();
    }

    public void cancel() {
        generation++;
    }

    public void recognize(Bitmap bitmap, CustomLocale sourceLanguage, Listener listener) {
        final int current = ++generation;
        new Thread(() -> {
            TessBaseAPI api = null;
            ResultIterator iterator = null;
            try {
                String tessCode = tessCode(sourceLanguage);
                ensureTrainedData(tessCode, current, listener);
                if (current != generation) {
                    return;
                }
                postStatus(listener, current, context.getString(nie.translator.rtranslator.R.string.reading_picture));
                api = new TessBaseAPI();
                boolean ready = api.init(context.getFilesDir().getAbsolutePath(), tessCode);
                if (!ready) {
                    postError(listener, current, context.getString(nie.translator.rtranslator.R.string.ocr_failed));
                    return;
                }
                api.setImage(bitmap);
                List<TextLine> lines = new ArrayList<>();
                iterator = api.getResultIterator();
                if (iterator != null) {
                    iterator.begin();
                    do {
                        if (current != generation) {
                            return;
                        }
                        String text = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE);
                        float confidence = iterator.confidence(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE);
                        Rect bounds = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE);
                        addLine(lines, text, confidence, bounds);
                    } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE));
                }
                if (lines.isEmpty()) {
                    String whole = api.getUTF8Text();
                    addLine(lines, whole, 100, new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight()));
                }
                Collections.sort(lines, (a, b) -> {
                    int top = Integer.compare(a.bounds.top, b.bounds.top);
                    return top != 0 ? top : Integer.compare(a.bounds.left, b.bounds.left);
                });
                if (lines.size() > MAX_LINES) {
                    lines = new ArrayList<>(lines.subList(0, MAX_LINES));
                }
                List<TextLine> result = lines;
                if (current == generation) {
                    mainHandler.post(() -> {
                        if (current == generation) {
                            listener.onRecognized(result);
                        }
                    });
                }
            } catch (Exception e) {
                postError(listener, current, context.getString(nie.translator.rtranslator.R.string.ocr_failed));
            } finally {
                if (iterator != null) {
                    iterator.delete();
                }
                if (api != null) {
                    api.recycle();
                }
            }
        }, "image-ocr").start();
    }

    private static void addLine(List<TextLine> lines, String text, float confidence, Rect bounds) {
        if (text == null || bounds == null || confidence < 35f) {
            return;
        }
        String cleaned = text.replace("\n", " ").trim();
        if (cleaned.length() < 2 || bounds.width() < 8 || bounds.height() < 8) {
            return;
        }
        lines.add(new TextLine(cleaned, bounds));
    }

    private File ensureTrainedData(String tessCode, int current, Listener listener) throws Exception {
        File dir = new File(context.getFilesDir(), "tessdata");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("tessdata");
        }
        File destination = new File(dir, tessCode + ".traineddata");
        if (destination.isFile() && destination.length() > 100_000) {
            return destination;
        }
        postStatus(listener, current, context.getString(nie.translator.rtranslator.R.string.downloading_ocr));
        File temporary = new File(dir, tessCode + ".traineddata.part");
        HttpURLConnection connection = (HttpURLConnection) new URL(TESSDATA_URL + tessCode + ".traineddata").openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(60000);
        connection.setRequestProperty("User-Agent", "RTranslator");
        connection.connect();
        int responseCode = connection.getResponseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
            connection.disconnect();
            throw new IllegalStateException("download " + responseCode);
        }
        try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(temporary)) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (current != generation) {
                    temporary.delete();
                    throw new InterruptedException();
                }
                output.write(buffer, 0, read);
            }
        } finally {
            connection.disconnect();
        }
        if (temporary.length() < 100_000 || !temporary.renameTo(destination)) {
            temporary.delete();
            throw new IllegalStateException("traineddata");
        }
        return destination;
    }

    private void postStatus(Listener listener, int current, String message) {
        if (current == generation) {
            mainHandler.post(() -> {
                if (current == generation) {
                    listener.onStatus(message);
                }
            });
        }
    }

    private void postError(Listener listener, int current, String message) {
        if (current == generation) {
            mainHandler.post(() -> {
                if (current == generation) {
                    listener.onError(message);
                }
            });
        }
    }

    static String tessCode(CustomLocale locale) {
        if (locale == null) {
            return "eng";
        }
        String code = locale.getCode();
        String mapped = TESS_CODES.get(code);
        if (mapped == null) {
            mapped = TESS_CODES.get(locale.getLanguage());
        }
        return mapped == null ? "eng" : mapped;
    }

    private static Map<String, String> tessCodes() {
        Map<String, String> map = new HashMap<>();
        map.put("af", "afr");
        map.put("am", "amh");
        map.put("ar", "ara");
        map.put("as", "asm");
        map.put("az", "aze");
        map.put("be", "bel");
        map.put("bg", "bul");
        map.put("bn", "ben");
        map.put("bo", "bod");
        map.put("bs", "bos");
        map.put("ca", "cat");
        map.put("ceb", "ceb");
        map.put("cs", "ces");
        map.put("cy", "cym");
        map.put("da", "dan");
        map.put("de", "deu");
        map.put("el", "ell");
        map.put("en", "eng");
        map.put("eo", "epo");
        map.put("es", "spa");
        map.put("et", "est");
        map.put("eu", "eus");
        map.put("fa", "fas");
        map.put("fi", "fin");
        map.put("fil", "fil");
        map.put("fr", "fra");
        map.put("fy", "fry");
        map.put("ga", "gle");
        map.put("gd", "gla");
        map.put("gl", "glg");
        map.put("gu", "guj");
        map.put("he", "heb");
        map.put("hi", "hin");
        map.put("hr", "hrv");
        map.put("ht", "hat");
        map.put("hu", "hun");
        map.put("hy", "hye");
        map.put("id", "ind");
        map.put("in", "ind");
        map.put("is", "isl");
        map.put("it", "ita");
        map.put("iw", "heb");
        map.put("ja", "jpn");
        map.put("jv", "jav");
        map.put("ka", "kat");
        map.put("kk", "kaz");
        map.put("kk-CYRL", "kaz");
        map.put("km", "khm");
        map.put("kn", "kan");
        map.put("ko", "kor");
        map.put("ku", "kmr");
        map.put("ky", "kir");
        map.put("lo", "lao");
        map.put("lt", "lit");
        map.put("lv", "lav");
        map.put("lb", "ltz");
        map.put("mk", "mkd");
        map.put("ml", "mal");
        map.put("mn", "mon");
        map.put("mn-CYRL", "mon");
        map.put("mr", "mar");
        map.put("ms", "msa");
        map.put("mt", "mlt");
        map.put("my", "mya");
        map.put("nb", "nor");
        map.put("ne", "nep");
        map.put("nl", "nld");
        map.put("nn", "nor");
        map.put("no", "nor");
        map.put("or", "ori");
        map.put("pa", "pan");
        map.put("pl", "pol");
        map.put("ps", "pus");
        map.put("pt", "por");
        map.put("ro", "ron");
        map.put("ru", "rus");
        map.put("sa", "san");
        map.put("sd", "snd");
        map.put("si", "sin");
        map.put("sk", "slk");
        map.put("sl", "slv");
        map.put("sq", "sqi");
        map.put("sr", "srp");
        map.put("su", "sun");
        map.put("sv", "swe");
        map.put("sw", "swa");
        map.put("ta", "tam");
        map.put("te", "tel");
        map.put("tg", "tgk");
        map.put("th", "tha");
        map.put("tl", "fil");
        map.put("tr", "tur");
        map.put("tt", "tat");
        map.put("ug", "uig");
        map.put("uk", "ukr");
        map.put("ur", "urd");
        map.put("uz", "uzb");
        map.put("vi", "vie");
        map.put("yi", "yid");
        map.put("yo", "yor");
        map.put("zh", "chi_sim");
        map.put("zh-CN", "chi_sim");
        map.put("zh-SG", "chi_sim");
        map.put("zh-HANS", "chi_sim");
        map.put("zh-TW", "chi_tra");
        map.put("zh-HK", "chi_tra");
        map.put("zh-MO", "chi_tra");
        map.put("zh-HANT", "chi_tra");
        return map;
    }
}
