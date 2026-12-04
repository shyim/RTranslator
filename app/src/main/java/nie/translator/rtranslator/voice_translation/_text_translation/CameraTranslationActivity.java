package nie.translator.rtranslator.voice_translation._text_translation;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.exifinterface.media.ExifInterface;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;

/**
 * Take or pick a picture, read the text in it, and draw the translation over each line.
 */
public class CameraTranslationActivity extends AppCompatActivity {
    private static final int MAX_IMAGE_SIDE = 1600;

    private PreviewView previewView;
    private TranslationOverlayView overlayView;
    private TextView statusView;
    private ImageButton shutterButton;
    private AppCompatImageButton galleryButton;
    private AppCompatImageButton copyButton;
    private Button retakeButton;
    private ImageCapture imageCapture;
    private ImageTextRecognizer recognizer;
    private ExecutorService cameraExecutor;
    private Bitmap picture;
    private List<ImageTextRecognizer.TextLine> lines;
    private int translationIndex;
    private int session;

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    startCamera();
                } else {
                    statusView.setText(R.string.camera_permission_required);
                }
            });

    private final ActivityResultLauncher<PickVisualMediaRequest> galleryLauncher =
            registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) {
                    readPicture(copyToCache(uri));
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_camera_translation);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);

        previewView = findViewById(R.id.cameraPreview);
        overlayView = findViewById(R.id.translationOverlay);
        statusView = findViewById(R.id.cameraStatus);
        shutterButton = findViewById(R.id.shutterButton);
        galleryButton = findViewById(R.id.galleryButton);
        copyButton = findViewById(R.id.copyPictureTranslation);
        retakeButton = findViewById(R.id.retakeButton);
        recognizer = new ImageTextRecognizer(this);
        cameraExecutor = Executors.newSingleThreadExecutor();

        findViewById(R.id.closeCameraButton).setOnClickListener(v -> finish());
        shutterButton.setOnClickListener(v -> takePicture());
        galleryButton.setOnClickListener(v -> galleryLauncher.launch(
                new PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                        .build()));
        retakeButton.setOnClickListener(v -> showCamera());
        copyButton.setOnClickListener(v -> copyTranslation());

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                ProcessCameraProvider provider = future.get();
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());
                imageCapture = new ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .build();
                provider.unbindAll();
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture);
            } catch (Exception e) {
                statusView.setText(R.string.camera_permission_required);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void takePicture() {
        if (imageCapture == null) {
            return;
        }
        File file = new File(getCacheDir(), "camera_translate.jpg");
        ImageCapture.OutputFileOptions options = new ImageCapture.OutputFileOptions.Builder(file).build();
        imageCapture.takePicture(options, cameraExecutor, new ImageCapture.OnImageSavedCallback() {
            @Override
            public void onImageSaved(@NonNull ImageCapture.OutputFileResults outputFileResults) {
                runOnUiThread(() -> readPicture(file));
            }

            @Override
            public void onError(@NonNull ImageCaptureException exception) {
                runOnUiThread(() -> Toast.makeText(CameraTranslationActivity.this, R.string.ocr_failed, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private File copyToCache(Uri uri) {
        File file = new File(getCacheDir(), "gallery_translate.jpg");
        try (InputStream input = getContentResolver().openInputStream(uri);
             FileOutputStream output = new FileOutputStream(file)) {
            if (input == null) {
                return null;
            }
            byte[] buffer = new byte[16384];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return file;
        } catch (Exception e) {
            return null;
        }
    }

    private void readPicture(File file) {
        if (file == null || !file.isFile()) {
            Toast.makeText(this, R.string.ocr_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        Global global = (Global) getApplication();
        if (global.getTranslator() == null) {
            Toast.makeText(this, R.string.translator_not_ready, Toast.LENGTH_SHORT).show();
            return;
        }
        Bitmap bitmap = decodeBitmap(file);
        if (bitmap == null) {
            Toast.makeText(this, R.string.ocr_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        if (picture != null && picture != bitmap) {
            picture.recycle();
        }
        picture = bitmap;
        lines = null;
        final int current = ++session;
        previewView.setVisibility(View.GONE);
        overlayView.setVisibility(View.VISIBLE);
        overlayView.setPicture(bitmap, null);
        shutterButton.setVisibility(View.GONE);
        retakeButton.setVisibility(View.VISIBLE);
        copyButton.setVisibility(View.INVISIBLE);
        statusView.setText(R.string.reading_picture);
        recognizer.recognize(bitmap, global.getFirstTextLanguage(true), new ImageTextRecognizer.Listener() {
            @Override
            public void onStatus(String message) {
                if (current == session) {
                    statusView.setText(message);
                }
            }

            @Override
            public void onRecognized(List<ImageTextRecognizer.TextLine> recognized) {
                if (current != session || isFinishing()) {
                    return;
                }
                if (recognized.isEmpty()) {
                    statusView.setText(R.string.no_text_found);
                    return;
                }
                lines = recognized;
                overlayView.setPicture(picture, lines);
                translateFrom(0, current);
            }

            @Override
            public void onError(String message) {
                if (current == session) {
                    statusView.setText(message);
                }
            }
        });
    }

    private void translateFrom(int index, int current) {
        if (current != session || isFinishing()) {
            return;
        }
        if (lines == null || index >= lines.size()) {
            statusView.setText(R.string.picture_translation_ready);
            copyButton.setVisibility(View.VISIBLE);
            return;
        }
        translationIndex = index;
        statusView.setText(getString(R.string.translating_picture, index + 1, lines.size()));
        ImageTextRecognizer.TextLine line = lines.get(index);
        Global global = (Global) getApplication();
        Translator translator = global.getTranslator();
        if (translator == null) {
            statusView.setText(R.string.translator_not_ready);
            return;
        }
        CustomLocale source = global.getFirstTextLanguage(true);
        CustomLocale target = global.getSecondTextLanguage(true);
        translator.translate(line.text, source, target, 1, false, Global.RTranslatorMode.TEXT_TRANSLATION_MODE, new Translator.TranslateListener() {
            private boolean finished;

            @Override
            public void onTranslatedText(String textToTranslate, String translatedText, String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
                if (!isFinal || finished || current != session || translationIndex != index) {
                    return;
                }
                finished = true;
                line.translation = translatedText == null || translatedText.trim().isEmpty() ? line.text : translatedText.trim();
                overlayView.refresh();
                translateFrom(index + 1, current);
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                if (finished || current != session || translationIndex != index) {
                    return;
                }
                finished = true;
                line.translation = line.text;
                overlayView.refresh();
                translateFrom(index + 1, current);
            }
        });
    }

    private void showCamera() {
        session++;
        recognizer.cancel();
        if (picture != null) {
            picture.recycle();
            picture = null;
        }
        lines = null;
        overlayView.setVisibility(View.GONE);
        previewView.setVisibility(View.VISIBLE);
        shutterButton.setVisibility(View.VISIBLE);
        retakeButton.setVisibility(View.GONE);
        copyButton.setVisibility(View.INVISIBLE);
        statusView.setText("");
    }

    private void copyTranslation() {
        if (lines == null || lines.isEmpty()) {
            return;
        }
        StringBuilder builder = new StringBuilder();
        for (ImageTextRecognizer.TextLine line : lines) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(line.translation == null ? line.text : line.translation);
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("translation", builder.toString()));
    }

    private static Bitmap decodeBitmap(File file) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        int sample = 1;
        while (bounds.outWidth / sample > MAX_IMAGE_SIDE || bounds.outHeight / sample > MAX_IMAGE_SIDE) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = Math.max(1, sample);
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (bitmap == null) {
            return null;
        }
        int rotation = exifRotation(file.getAbsolutePath());
        if (rotation == 0) {
            return bitmap;
        }
        Matrix matrix = new Matrix();
        matrix.postRotate(rotation);
        Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        if (rotated != bitmap) {
            bitmap.recycle();
        }
        return rotated;
    }

    private static int exifRotation(String path) {
        try {
            ExifInterface exif = new ExifInterface(path);
            switch (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                    return 90;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    return 180;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    return 270;
                default:
                    return 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }

    @Override
    protected void onDestroy() {
        recognizer.cancel();
        cameraExecutor.shutdown();
        if (picture != null) {
            picture.recycle();
        }
        super.onDestroy();
    }
}
