package io.hardscan.mobile;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteException;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.exifinterface.media.ExifInterface;

import java.io.File;
import java.io.IOException;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;

public final class MainActivity extends ComponentActivity {
    private static final int BACKGROUND = 0xff0e141b;
    private static final int PANEL = 0xff1a2530;
    private static final int MUTED = 0xffadbbc9;
    private static final int TEXT = 0xfff0f4f8;
    private static final int ACCENT = 0xffa5ed43;

    private Inventory inventory;
    private LinearLayout content;
    private String site;
    private String siteInput = "";
    private Bundle draft;
    private String pendingPhoto;
    private Long selectedEntry;
    private EditText siteField;
    private EditText codeField;
    private EditText commentField;

    private final ActivityResultLauncher<Intent> scanner =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (draft == null || result.getResultCode() != RESULT_OK || result.getData() == null) return;
                rememberFields();
                draft.putString("code", result.getData().getStringExtra(ScanActivity.CODE));
                draft.putString("format", result.getData().getStringExtra(ScanActivity.FORMAT));
                render();
            });

    private final ActivityResultLauncher<Uri> camera =
            registerForActivityResult(new ActivityResultContracts.TakePicture(), success -> {
                if (pendingPhoto == null) return;
                File captured = photoFile(pendingPhoto);
                if (draft != null && success && captured.length() > 0) {
                    rememberFields();
                    deletePhoto(draft.getString("photo"));
                    draft.putString("photo", pendingPhoto);
                } else {
                    deletePhoto(pendingPhoto);
                    if (success) message("Камера не сохранила снимок.");
                }
                pendingPhoto = null;
                render();
            });

    private final ActivityResultLauncher<String> photoPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), allowed -> {
                if (allowed && draft != null) takePhoto();
                else message("Разрешите доступ к камере в настройках Android.");
            });

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        inventory = new Inventory(this);
        if (state != null) {
            site = state.getString("site");
            siteInput = state.getString("siteInput", "");
            draft = state.getBundle("draft");
            pendingPhoto = state.getString("pendingPhoto");
            if (state.containsKey("entry")) selectedEntry = state.getLong("entry");
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (draft != null) confirmDiscard();
                else if (selectedEntry != null) {
                    selectedEntry = null;
                    render();
                } else if (site != null) {
                    site = null;
                    render();
                } else finish();
            }
        });
        render();
    }

    private void render() {
        siteField = null;
        codeField = null;
        commentField = null;

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BACKGROUND);
        Ui.insets(scroll, true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(14), dp(20), dp(24));
        content.setFocusableInTouchMode(true);
        scroll.addView(content);
        setContentView(scroll);

        if (site == null) showSites();
        else if (draft != null) showDraft();
        else if (selectedEntry != null) showEquipment();
        else showSite();
    }

    private void showSites() {
        label(content, "HardScan", 30, ACCENT, 0).setTypeface(null, android.graphics.Typeface.BOLD);
        title("Площадки");
        label(content, "Номер площадки", 14, MUTED, 16);
        siteField = field("Например, MSK-042", siteInput, false);
        siteField.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        siteField.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_GO) return false;
            openSite(siteField.getText().toString());
            return true;
        });
        action("Открыть площадку", true, () -> openSite(siteField.getText().toString()));

        List<String> sites = inventory.sites();
        if (!sites.isEmpty()) label(content, "Сохранённые площадки", 18, TEXT, 24);
        for (String saved : sites) action(saved, false, () -> openSite(saved));
    }

    private void openSite(String value) {
        String number = value.trim();
        if (number.isEmpty()) {
            siteField.setError("Введите номер площадки");
            return;
        }
        try {
            inventory.openSite(number);
            hideKeyboard();
            site = number;
            siteInput = "";
            render();
        } catch (SQLiteException e) {
            message("Не удалось открыть площадку.");
        }
    }

    private void showSite() {
        action("‹ Все площадки", false, () -> {
            site = null;
            render();
        });
        title("Площадка " + site);
        action("Сканировать бирку", true, () -> startDraft(true));
        action("Сканировать по фото", false, () -> {
            startDraft(false);
            launchScanner(true);
        });
        action("Ввести код вручную", false, () -> startDraft(false));

        List<Inventory.Equipment> entries = inventory.equipment(site);
        label(content, "Оборудование · " + entries.size(), 18, TEXT, 22);
        if (entries.isEmpty()) label(content, "На площадке пока нет записей.", 15, MUTED, 10);
        for (Inventory.Equipment entry : entries) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.background(this, PANEL, 14));
            card.setPadding(dp(14), dp(13), dp(14), dp(13));
            card.setFocusable(true);
            card.setOnClickListener(v -> {
                selectedEntry = entry.id();
                render();
            });
            add(content, card, 9);
            label(card, entry.code(), 17, TEXT, 0).setMaxLines(2);
            String summary = formatLabel(entry.format());
            if (entry.photo() != null) summary += " · Фото";
            label(card, summary, 13, ACCENT, 5);
            if (!entry.comment().isEmpty()) {
                TextView comment = label(card, entry.comment(), 14, MUTED, 5);
                comment.setMaxLines(2);
                comment.setEllipsize(TextUtils.TruncateAt.END);
            }
        }
    }

    private void showEquipment() {
        action("‹ Оборудование площадки", false, () -> {
            selectedEntry = null;
            render();
        });
        for (Inventory.Equipment entry : inventory.equipment(site)) {
            if (entry.id() != selectedEntry) continue;
            title("Бирка оборудования");
            label(content, "Площадка " + site, 15, MUTED, 6);
            label(content, "Код · " + formatLabel(entry.format()), 14, ACCENT, 16);
            TextView code = label(content, entry.code(), 19, TEXT, 4);
            code.setTextIsSelectable(true);
            label(content, DateFormat.getDateTimeInstance().format(new Date(entry.savedAt())), 14, MUTED, 8);
            if (!entry.comment().isEmpty()) {
                label(content, "Комментарий", 14, MUTED, 18);
                label(content, entry.comment(), 16, TEXT, 5).setTextIsSelectable(true);
            }
            if (entry.photo() != null) showPhoto(entry.photo());
            return;
        }
        label(content, "Запись не найдена.", 16, MUTED, 10);
    }

    private void startDraft(boolean scan) {
        draft = new Bundle();
        render();
        if (scan) launchScanner();
    }

    private void showDraft() {
        action("‹ Оборудование площадки", false, this::confirmDiscard);
        title("Новая бирка");
        label(content, "Площадка " + site, 15, MUTED, 6);
        label(content, "Штрихкод", 14, MUTED, 18);
        codeField = field("Введите или отсканируйте код", draft.getString("code", ""), true);
        codeField.setMinLines(1);
        codeField.setMaxLines(4);
        String format = draft.getString("format");
        if (format != null) label(content, formatLabel(format), 13, ACCENT, 5);
        action(format == null ? "Сканировать бирку" : "Сканировать заново", false, this::launchScanner);
        action("Сканировать по фото", false, () -> launchScanner(true));
        label(content, "Комментарий", 14, MUTED, 16);
        commentField = field("Что это за оборудование?", draft.getString("comment", ""), true);
        commentField.setMinLines(3);

        String photo = draft.getString("photo");
        if (photo != null) {
            showPhoto(photo);
            action("Прочитать коды с этого фото", false, () -> launchScanner(true, photo));
        }
        action(photo == null ? "Сфотографировать" : "Переснять фото", false, () -> {
            rememberFields();
            hideKeyboard();
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED) takePhoto();
            else photoPermission.launch(Manifest.permission.CAMERA);
        });
        action("Сохранить оборудование", true, this::save);
    }

    private void launchScanner() {
        launchScanner(false);
    }

    private void launchScanner(boolean photoOnly) {
        launchScanner(photoOnly, null);
    }

    private void launchScanner(boolean photoOnly, String photo) {
        rememberFields();
        hideKeyboard();
        Intent scan = new Intent(this, ScanActivity.class).putExtra(ScanActivity.PHOTO_ONLY, photoOnly);
        if (photo != null) scan.setData(FileProvider.getUriForFile(this, getPackageName() + ".photos", photoFile(photo)));
        scanner.launch(scan);
    }

    private void takePhoto() {
        try {
            pendingPhoto = File.createTempFile("equipment-", ".jpg", photoDirectory()).getName();
            camera.launch(FileProvider.getUriForFile(this, getPackageName() + ".photos", photoFile(pendingPhoto)));
        } catch (ActivityNotFoundException | IllegalArgumentException | SecurityException | IOException e) {
            deletePhoto(pendingPhoto);
            pendingPhoto = null;
            message("Не удалось открыть приложение камеры.");
        }
    }

    private void save() {
        rememberFields();
        String code = draft.getString("code", "");
        if (code.trim().isEmpty()) {
            codeField.setError("Введите или отсканируйте штрихкод");
            codeField.requestFocus();
            return;
        }
        try {
            inventory.save(site, code, draft.getString("format", "MANUAL"),
                    draft.getString("comment", "").trim(), draft.getString("photo"));
        } catch (SQLiteException e) {
            message("Не удалось сохранить запись.");
            return;
        }
        draft = null;
        hideKeyboard();
        render();
        message("Оборудование сохранено.");
    }

    private void confirmDiscard() {
        rememberFields();
        if (draft.getString("code", "").isEmpty() && draft.getString("comment", "").isEmpty()
                && draft.getString("photo") == null) {
            discard();
            return;
        }
        new android.app.AlertDialog.Builder(this).setTitle("Закрыть без сохранения?")
                .setMessage("Введённые данные и снимок этой бирки будут удалены.")
                .setNegativeButton("Продолжить ввод", null)
                .setPositiveButton("Закрыть", (dialog, which) -> discard())
                .show();
    }

    private void discard() {
        deletePhoto(draft.getString("photo"));
        draft = null;
        hideKeyboard();
        render();
    }

    private void rememberFields() {
        if (siteField != null) siteInput = siteField.getText().toString();
        if (draft == null || codeField == null) return;
        String code = codeField.getText().toString();
        if (!code.equals(draft.getString("code", ""))) draft.remove("format");
        draft.putString("code", code);
        draft.putString("comment", commentField.getText().toString());
    }

    private File photoDirectory() throws IOException {
        File folder = new File(getFilesDir(), "photos");
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create photo directory");
        return folder;
    }

    private File photoFile(String filename) {
        return new File(new File(getFilesDir(), "photos"), filename);
    }

    private void deletePhoto(String filename) {
        if (filename != null) photoFile(filename).delete();
    }

    private void showPhoto(String filename) {
        File file = photoFile(filename);
        Bitmap bitmap;
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file), (decoder, info, source) -> {
                    int width = info.getSize().getWidth();
                    int height = info.getSize().getHeight();
                    int longest = Math.max(width, height);
                    if (longest > 1600) decoder.setTargetSize(
                            Math.max(1, width * 1600 / longest), Math.max(1, height * 1600 / longest));
                });
            } else {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getPath(), options);
                options.inJustDecodeBounds = false;
                options.inSampleSize = 1;
                while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1600) {
                    options.inSampleSize *= 2;
                }
                bitmap = BitmapFactory.decodeFile(file.getPath(), options);
                if (bitmap != null) {
                    ExifInterface exif = new ExifInterface(file.getPath());
                    android.graphics.Matrix transform = new android.graphics.Matrix();
                    if (exif.isFlipped()) transform.postScale(-1, 1);
                    transform.postRotate(exif.getRotationDegrees());
                    bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(),
                            transform, true);
                }
            }
        } catch (IOException e) {
            bitmap = null;
        }
        if (bitmap == null) {
            label(content, "Фото недоступно.", 14, MUTED, 12);
            return;
        }
        ImageView image = new ImageView(this);
        image.setImageBitmap(bitmap);
        image.setContentDescription("Фотография оборудования");
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setAdjustViewBounds(true);
        image.setMaxHeight(dp(440));
        add(content, image, 12);
    }

    private void title(String value) {
        label(content, value, 26, TEXT, 12).setTypeface(null, android.graphics.Typeface.BOLD);
    }

    private TextView label(LinearLayout parent, String value, int size, int color, int margin) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        add(parent, view, margin);
        return view;
    }

    private EditText field(String hint, String value, boolean multiline) {
        EditText view = new EditText(this);
        view.setTextSize(17);
        view.setTextColor(TEXT);
        view.setHintTextColor(MUTED);
        view.setHint(hint);
        view.setInputType(InputType.TYPE_CLASS_TEXT | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        view.setGravity(Gravity.TOP | Gravity.START);
        view.setBackground(Ui.background(this, PANEL, 12));
        view.setPadding(dp(14), dp(13), dp(14), dp(13));
        view.setText(value);
        add(content, view, 6);
        return view;
    }

    private void action(String value, boolean primary, Runnable click) {
        Button button = new Button(this);
        button.setText(value);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setTextColor(primary ? BACKGROUND : TEXT);
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(primary ? 0x330e141b : 0x33ffffff),
                Ui.background(this, primary ? ACCENT : PANEL, 12), null));
        button.setOnClickListener(v -> click.run());
        add(content, button, 9);
    }

    private void add(LinearLayout parent, View view, int margin) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(margin);
        parent.addView(view, layout);
    }

    private String formatLabel(String format) {
        return "MANUAL".equals(format) ? "Ручной ввод" : format.replace('_', ' ');
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(focus.getWindowToken(), 0);
    }

    private void message(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Ui.dp(this, value);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        rememberFields();
        state.putString("site", site);
        state.putString("siteInput", siteInput);
        state.putBundle("draft", draft);
        state.putString("pendingPhoto", pendingPhoto);
        if (selectedEntry != null) state.putLong("entry", selectedEntry);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        inventory.close();
        super.onDestroy();
    }
}
