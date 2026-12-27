package de.steffen.immichframe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.util.Log;
import android.view.ContextMenu;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.Surface;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

public final class MainActivity extends Activity {
    static final String PREFERENCES_NAME = "frame_settings";
    private static final int REQUEST_TIMEOUT_MS = 20000;
    private static final int PHOTO_BATCH_SIZE = 100;
    private static final int MENU_PHOTO_INFORMATION = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<Album> albums = new ArrayList<>();
    private final List<String> photoIds = new ArrayList<>();
    private boolean loadingPhotoBatch;

    private SharedPreferences preferences;
    private EditText serverInput;
    private EditText apiKeyInput;
    private EditText intervalInput;
    private Spinner sourceSpinner;
    private Spinner albumSpinner;
    private CheckBox autostartCheck;
    private TextView settingsStatus;
    private ImageView photoView;
    private TextView slideshowStatus;
    private View slideshowControls;
    private View slideshowView;
    private String selectedAlbumId;
    private int photoIndex;
    private int generation;
    private boolean playing;
    private boolean revealingControlsGesture;
    private float touchDownX;
    private float touchDownY;
    private int touchSlop;
    private String currentPhotoId;
    private int currentScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private int pendingScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private OrientationEventListener orientationListener;

    private final Runnable advanceRunnable = new Runnable() {
        @Override
        public void run() {
            displayNextPhoto(generation);
        }
    };

    private final Runnable controlsAutoHideRunnable = () -> {
        if (playing && slideshowControls != null) {
            slideshowControls.setVisibility(View.GONE);
            slideshowStatus.setVisibility(View.GONE);
        }
    };

    private final Runnable applyPendingOrientationRunnable = () -> {
        int orientation = pendingScreenOrientation;
        pendingScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        if (isScreenOrientation(orientation) && orientation != currentScreenOrientation) {
            currentScreenOrientation = orientation;
            setRequestedOrientation(orientation);
            saveScreenOrientation(orientation);
        }
    };

    private final Runnable hiddenPhotoLongPressRunnable = () -> {
        if (revealingControlsGesture && playing && currentPhotoId != null && photoView != null) {
            openContextMenu(photoView);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE);
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        int savedOrientation = preferences.getInt("screen_orientation",
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        if (isScreenOrientation(savedOrientation)) {
            currentScreenOrientation = savedOrientation;
            setRequestedOrientation(savedOrientation);
        } else {
            currentScreenOrientation = getCurrentScreenOrientation();
            saveScreenOrientation(currentScreenOrientation);
        }
        orientationListener = new OrientationEventListener(this) {
            @Override
            public void onOrientationChanged(int orientation) {
                if (orientation != ORIENTATION_UNKNOWN) {
                    scheduleSensorOrientation(orientation);
                }
            }
        };

        if (preferences.getString("server", "").isEmpty()
                || preferences.getString("api_key", "").isEmpty()) {
            showSettings(false);
        } else {
            startSlideshow();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (orientationListener.canDetectOrientation()) {
            orientationListener.enable();
        }
    }

    @Override
    protected void onPause() {
        orientationListener.disable();
        handler.removeCallbacks(applyPendingOrientationRunnable);
        pendingScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        super.onPause();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int orientation = newConfig.orientation == Configuration.ORIENTATION_PORTRAIT
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
                        ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        if (isScreenOrientation(orientation)) {
            currentScreenOrientation = orientation;
            saveScreenOrientation(orientation);
        }
    }

    @Override
    protected void onDestroy() {
        playing = false;
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (slideshowView != null && !playing) {
            startSlideshow();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (playing && slideshowControls != null) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (slideshowControls.getVisibility() != View.VISIBLE) {
                    showSlideshowControls();
                    revealingControlsGesture = true;
                    touchDownX = event.getX();
                    touchDownY = event.getY();
                    handler.postDelayed(hiddenPhotoLongPressRunnable,
                            ViewConfiguration.getLongPressTimeout());
                    return true;
                }
                showSlideshowControls();
            }
            if (revealingControlsGesture) {
                if (action == MotionEvent.ACTION_MOVE) {
                    float dx = event.getX() - touchDownX;
                    float dy = event.getY() - touchDownY;
                    if (dx * dx + dy * dy > touchSlop * touchSlop) {
                        handler.removeCallbacks(hiddenPhotoLongPressRunnable);
                    }
                } else if (action == MotionEvent.ACTION_UP
                        || action == MotionEvent.ACTION_CANCEL) {
                    handler.removeCallbacks(hiddenPhotoLongPressRunnable);
                    revealingControlsGesture = false;
                }
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(hiddenPhotoLongPressRunnable);
                revealingControlsGesture = false;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private void showSettings(boolean showError) {
        playing = false;
        generation++;
        handler.removeCallbacks(controlsAutoHideRunnable);
        slideshowControls = null;
        handler.removeCallbacks(advanceRunnable);
        selectedAlbumId = preferences.getString("album_id", "");
        getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setFocusableInTouchMode(true);
        scroll.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(28), dp(20), dp(28), dp(28));
        form.setBackgroundColor(Color.rgb(16, 20, 24));
        scroll.addView(form);

        TextView title = text("Immich Bilderrahmen", 28, Color.WHITE);
        form.addView(title, marginParams(-1, -2, 0, 0, 0, 10));
        form.addView(text("Serveradresse (z. B. https://immich.example.org)", 16, Color.LTGRAY));
        serverInput = editText(preferences.getString("server", ""), InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        form.addView(serverInput, marginParams(-1, dp(52), 0, 4, 0, 12));

        form.addView(text("Immich-API-Schlüssel", 16, Color.LTGRAY));
        apiKeyInput = editText(preferences.getString("api_key", ""), InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(apiKeyInput, marginParams(-1, dp(52), 0, 4, 0, 12));
        CheckBox showApiKeyCheck = new CheckBox(this);
        showApiKeyCheck.setText("API-Schlüssel anzeigen");
        showApiKeyCheck.setTextColor(Color.WHITE);
        showApiKeyCheck.setOnCheckedChangeListener((button, checked) -> {
            int selectionStart = apiKeyInput.getSelectionStart();
            int selectionEnd = apiKeyInput.getSelectionEnd();
            apiKeyInput.setTransformationMethod(checked
                    ? HideReturnsTransformationMethod.getInstance()
                    : PasswordTransformationMethod.getInstance());
            if (selectionStart >= 0 && selectionEnd >= 0) {
                apiKeyInput.setSelection(selectionStart, selectionEnd);
            }
        });
        form.addView(showApiKeyCheck, marginParams(-1, -2, 0, 0, 0, 8));
        form.addView(text("Verwende nach Möglichkeit einen API-Schlüssel mit nur Leserechten.",
                14, Color.LTGRAY), marginParams(-1, -2, 0, 0, 0, 12));

        Button loadAlbumsButton = button("Verbinden / Alben laden");
        form.addView(loadAlbumsButton, marginParams(-1, dp(52), 0, 4, 0, 12));
        loadAlbumsButton.setOnClickListener(v -> loadAlbums());

        form.addView(text("Bilderquelle", 16, Color.LTGRAY));
        sourceSpinner = new Spinner(this);
        ArrayAdapter<String> sourceAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item,
                new String[]{"Alle Bilder", "Favoriten", "Album"});
        sourceAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sourceSpinner.setAdapter(sourceAdapter);
        String savedSource = preferences.getString("source", "all");
        sourceSpinner.setSelection("favorites".equals(savedSource) ? 1
                : "album".equals(savedSource) ? 2 : 0);
        form.addView(sourceSpinner, marginParams(-1, dp(52), 0, 4, 0, 8));

        albumSpinner = new Spinner(this);
        form.addView(albumSpinner, marginParams(-1, dp(52), 0, 4, 0, 12));
        updateAlbumSpinner();
        albumSpinner.setVisibility(sourceSpinner.getSelectedItemPosition() == 2
                ? View.VISIBLE : View.GONE);
        sourceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                albumSpinner.setVisibility(position == 2 ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                albumSpinner.setVisibility(View.GONE);
            }
        });

        form.addView(text("Anzeigedauer pro Bild (Minuten)", 16, Color.LTGRAY));
        intervalInput = editText(preferences.getString("interval_minutes", "5"),
                InputType.TYPE_CLASS_NUMBER);
        form.addView(intervalInput, marginParams(-1, dp(52), 0, 4, 0, 8));
        form.addView(text("Zufällige Reihenfolge", 15, Color.LTGRAY));

        autostartCheck = new CheckBox(this);
        autostartCheck.setText("Beim Einschalten automatisch starten");
        autostartCheck.setTextColor(Color.WHITE);
        autostartCheck.setChecked(preferences.getBoolean("autostart", true));
        form.addView(autostartCheck, marginParams(-1, -2, 0, 4, 0, 12));

        form.addView(text("HTTPS wird empfohlen. Bei HTTP wird der API-Schlüssel "
                + "unverschlüsselt übertragen.", 14, Color.LTGRAY),
                marginParams(-1, -2, 0, 0, 0, 8));

        settingsStatus = text(showError ? "Verbindung fehlgeschlagen. Einstellungen prüfen."
                : "Beim ersten Start bitte Server und API-Schlüssel eintragen.",
                15, showError ? Color.RED : Color.LTGRAY);
        form.addView(settingsStatus, marginParams(-1, -2, 0, 4, 0, 12));

        Button startButton = button("Speichern und starten");
        form.addView(startButton, marginParams(-1, dp(56), 0, 8, 0, 4));
        startButton.setOnClickListener(v -> saveSettingsAndStart());

        setContentView(scroll);
        scroll.post(() -> {
            scroll.requestFocus();
            scroll.scrollTo(0, 0);
        });
    }

    private void scheduleSensorOrientation(int angle) {
        boolean naturalAlignment = angle < 35 || (angle >= 145 && angle < 215) || angle >= 325;
        boolean quarterTurnAlignment = (angle >= 55 && angle < 125)
                || (angle >= 235 && angle < 305);
        if (!naturalAlignment && !quarterTurnAlignment) {
            handler.removeCallbacks(applyPendingOrientationRunnable);
            pendingScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
            return;
        }

        boolean naturalPortrait = isNaturalPortrait();
        int orientation = naturalAlignment
                ? (naturalPortrait ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
                : (naturalPortrait ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        if (orientation == currentScreenOrientation) {
            handler.removeCallbacks(applyPendingOrientationRunnable);
            pendingScreenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
            return;
        }
        if (orientation != pendingScreenOrientation) {
            handler.removeCallbacks(applyPendingOrientationRunnable);
            pendingScreenOrientation = orientation;
            handler.postDelayed(applyPendingOrientationRunnable, 1200);
        }
    }

    private boolean isNaturalPortrait() {
        boolean currentPortrait = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_PORTRAIT;
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        boolean quarterTurn = rotation == Surface.ROTATION_90
                || rotation == Surface.ROTATION_270;
        return currentPortrait != quarterTurn;
    }

    private int getCurrentScreenOrientation() {
        int orientation = getResources().getConfiguration().orientation;
        return orientation == Configuration.ORIENTATION_PORTRAIT
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
    }

    private boolean isScreenOrientation(int orientation) {
        return orientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                || orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
    }

    private void saveScreenOrientation(int orientation) {
        if (!preferences.edit().putInt("screen_orientation", orientation).commit()) {
            Log.e(MainActivity.class.getSimpleName(), "Could not save screen orientation.");
        }
    }

    private void loadAlbums() {
        String server = normalizeServer(serverInput.getText().toString());
        String key = apiKeyInput.getText().toString().trim();
        if (server.isEmpty() || key.isEmpty()) {
            settingsStatus.setText("Serveradresse und API-Schlüssel sind erforderlich.");
            settingsStatus.setTextColor(Color.RED);
            return;
        }

        settingsStatus.setText("Verbinde mit Immich …");
        settingsStatus.setTextColor(Color.LTGRAY);
        executor.execute(() -> {
            try {
                List<Album> loaded = fetchAlbums(server, key);
                handler.post(() -> {
                    if (isFinishing() || albumSpinner == null) {
                        return;
                    }
                    albums.clear();
                    albums.addAll(loaded);
                    updateAlbumSpinner();
                    settingsStatus.setText("Verbunden. " + loaded.size() + " Alben gefunden.");
                    settingsStatus.setTextColor(Color.rgb(128, 203, 196));
                });
            } catch (Exception e) {
                showSettingsError("Immich-Verbindung fehlgeschlagen: " + e.getMessage());
            }
        });
    }

    private void updateAlbumSpinner() {
        if (albumSpinner == null) {
            return;
        }
        List<String> names = new ArrayList<>();
        for (Album album : albums) {
            names.add(album.name);
        }
        if (names.isEmpty()) {
            names.add("Zuerst Alben laden");
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        albumSpinner.setAdapter(adapter);
        if (selectedAlbumId != null) {
            for (int i = 0; i < albums.size(); i++) {
                if (selectedAlbumId.equals(albums.get(i).id)) {
                    albumSpinner.setSelection(i);
                    break;
                }
            }
        }
    }

    private void saveSettingsAndStart() {
        String server = normalizeServer(serverInput.getText().toString());
        String key = apiKeyInput.getText().toString().trim();
        String minutesText = intervalInput.getText().toString().trim();
        if (server.isEmpty() || key.isEmpty()) {
            showSettingsError("Serveradresse und API-Schlüssel sind erforderlich.");
            return;
        }
        if (!server.startsWith("http://") && !server.startsWith("https://")) {
            showSettingsError("Die Serveradresse muss mit http:// oder https:// beginnen.");
            return;
        }

        int minutes;
        try {
            minutes = Integer.parseInt(minutesText);
        } catch (NumberFormatException e) {
            showSettingsError("Bitte eine Anzeigedauer in Minuten angeben.");
            return;
        }
        if (minutes < 1 || minutes > 1440) {
            showSettingsError("Die Anzeigedauer muss zwischen 1 und 1440 Minuten liegen.");
            return;
        }

        int sourcePosition = sourceSpinner.getSelectedItemPosition();
        boolean albumMode = sourcePosition == 2;
        if (albumMode) {
            int position = albumSpinner.getSelectedItemPosition();
            if (position < 0 || position >= albums.size()) {
                showSettingsError("Bitte zuerst die Alben laden und ein Album auswählen.");
                return;
            }
            selectedAlbumId = albums.get(position).id;
        }

        boolean saved = preferences.edit()
                .putString("server", server)
                .putString("api_key", key)
                .putString("source", sourcePosition == 1 ? "favorites"
                        : albumMode ? "album" : "all")
                .putString("album_id", albumMode ? selectedAlbumId : "")
                .putString("interval_minutes", String.valueOf(minutes))
                .putBoolean("autostart", autostartCheck.isChecked())
                .commit();
        if (!saved) {
            showSettingsError("Einstellungen konnten nicht dauerhaft gespeichert werden.");
            return;
        }
        startSlideshow();
    }

    private void startSlideshow() {
        String server = preferences.getString("server", "");
        String key = preferences.getString("api_key", "");
        if (server.isEmpty() || key.isEmpty()) {
            showSettings(false);
            return;
        }

        playing = true;
        int thisGeneration = ++generation;
        photoIds.clear();
        photoIndex = 0;
        loadingPhotoBatch = false;
        showSlideshowShell();
        loadNextPhotoBatch(thisGeneration);
    }

    private void loadNextPhotoBatch(int thisGeneration) {
        if (!isCurrent(thisGeneration) || loadingPhotoBatch) {
            return;
        }
        loadingPhotoBatch = true;
        slideshowStatus.setText("Lade " + PHOTO_BATCH_SIZE + " zufällige Bilder …");
        String server = preferences.getString("server", "");
        String key = preferences.getString("api_key", "");
        executor.execute(() -> {
            try {
                List<String> loaded = fetchPhotoBatch(server, key);
                handler.post(() -> {
                    if (!isCurrent(thisGeneration)) {
                        return;
                    }
                    loadingPhotoBatch = false;
                    photoIds.clear();
                    photoIds.addAll(loaded);
                    Collections.shuffle(photoIds);
                    photoIndex = 0;
                    if (photoIds.isEmpty()) {
                        slideshowStatus.setText("Keine Fotos für diese Auswahl gefunden.");
                    } else {
                        displayNextPhoto(thisGeneration);
                    }
                });
            } catch (Exception e) {
                handler.post(() -> {
                    if (isCurrent(thisGeneration)) {
                        loadingPhotoBatch = false;
                        slideshowStatus.setText("Immich-Fehler: " + e.getMessage());
                        handler.postDelayed(advanceRunnable, 30000);
                    }
                });
            }
        });
    }

    private void showSlideshowShell() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        photoView = new ImageView(this);
        photoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        registerForContextMenu(photoView);
        photoView.setOnLongClickListener(view -> {
            if (currentPhotoId == null) {
                return false;
            }
            openContextMenu(view);
            return true;
        });
        root.addView(photoView, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        controls.setPadding(dp(8), dp(8), dp(8), dp(8));
        controls.setBackgroundColor(0x99000000);
        Button settingsButton = button("Einstellungen");
        Button nextButton = button("Weiter");
        Button homeButton = button("Kodak-Menü");
        controls.addView(settingsButton, marginParams(-2, dp(48), 0, 0, dp(8), 0));
        controls.addView(nextButton, marginParams(-2, dp(48), 0, 0, dp(8), 0));
        controls.addView(homeButton, marginParams(-2, dp(48), 0, 0, 0, 0));
        FrameLayout.LayoutParams controlsParams =
                new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        root.addView(controls, controlsParams);
        slideshowControls = controls;

        slideshowStatus = text("", 15, Color.WHITE);
        slideshowStatus.setPadding(dp(12), dp(8), dp(12), dp(8));
        slideshowStatus.setBackgroundColor(0x99000000);
        FrameLayout.LayoutParams statusParams =
                new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        root.addView(slideshowStatus, statusParams);

        settingsButton.setOnClickListener(v -> showSettings(false));
        nextButton.setOnClickListener(v -> {
            handler.removeCallbacks(advanceRunnable);
            displayNextPhoto(generation);
        });
        homeButton.setOnClickListener(v -> returnToKodakMenu());

        slideshowView = root;
        setContentView(root);
        showSlideshowControls();
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View view,
                                    ContextMenu.ContextMenuInfo menuInfo) {
        super.onCreateContextMenu(menu, view, menuInfo);
        if (view == photoView && currentPhotoId != null) {
            menu.setHeaderTitle("Foto");
            menu.add(Menu.NONE, MENU_PHOTO_INFORMATION, Menu.NONE,
                    "Zum Laden der Bildinformationen drücken.");
        }
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_PHOTO_INFORMATION) {
            showPhotoInformation();
            return true;
        }
        return super.onContextItemSelected(item);
    }

    private void showSlideshowControls() {
        if (slideshowControls == null) {
            return;
        }
        slideshowControls.setVisibility(View.VISIBLE);
        slideshowStatus.setVisibility(View.VISIBLE);
        handler.removeCallbacks(controlsAutoHideRunnable);
        handler.postDelayed(controlsAutoHideRunnable, 5000);
    }

    private void returnToKodakMenu() {
        playing = false;
        generation++;
        handler.removeCallbacksAndMessages(null);
        slideshowControls = null;
        slideshowView = null;
        Intent homeIntent = new Intent(Intent.ACTION_MAIN);
        homeIntent.addCategory(Intent.CATEGORY_HOME);
        homeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(homeIntent);
        finish();
    }

    private void displayNextPhoto(int thisGeneration) {
        if (!isCurrent(thisGeneration)) {
            return;
        }
        if (photoIndex >= photoIds.size()) {
            photoIds.clear();
            photoIndex = 0;
            if (!loadingPhotoBatch) {
                loadNextPhotoBatch(thisGeneration);
            }
            return;
        }
        String photoId = photoIds.get(photoIndex++);
        String server = preferences.getString("server", "");
        String key = preferences.getString("api_key", "");
        slideshowStatus.setText("Lade Foto …");
        executor.execute(() -> {
            try {
                Bitmap bitmap = fetchThumbnail(server, key, photoId);
                handler.post(() -> {
                    if (!isCurrent(thisGeneration)) {
                        bitmap.recycle();
                        return;
                    }
                    photoView.setImageBitmap(bitmap);
                    currentPhotoId = photoId;
                    slideshowStatus.setText("");
                    scheduleNextPhoto(thisGeneration);
                });
            } catch (Exception e) {
                handler.post(() -> {
                    if (!isCurrent(thisGeneration)) {
                        return;
                    }
                    slideshowStatus.setText("Foto konnte nicht geladen werden: " + e.getMessage());
                    handler.postDelayed(advanceRunnable, 30000);
                });
            }
        });
    }

    private void showPhotoInformation() {
        String photoId = currentPhotoId;
        if (photoId == null || !playing) {
            return;
        }

        int thisGeneration = generation;
        String server = preferences.getString("server", "");
        String key = preferences.getString("api_key", "");
        handler.removeCallbacks(advanceRunnable);
        showSlideshowControls();
        slideshowStatus.setText("Lade Bildinformationen …");
        executor.execute(() -> {
            try {
                JSONObject asset = requestObject(server, key, "GET",
                        "/api/assets/" + photoId, null);
                String information = formatPhotoInformation(asset);
                handler.post(() -> {
                    if (!isCurrent(thisGeneration) || !photoId.equals(currentPhotoId)) {
                        return;
                    }
                    slideshowStatus.setText("");
                    AlertDialog dialog = new AlertDialog.Builder(this)
                            .setTitle("Bildinformationen")
                            .setMessage(information)
                            .setPositiveButton("Schließen", null)
                            .create();
                    dialog.setOnDismissListener(ignored ->
                            resumeSlideshowAfterInformation(thisGeneration, photoId));
                    dialog.show();
                });
            } catch (Exception e) {
                handler.post(() -> {
                    if (!isCurrent(thisGeneration) || !photoId.equals(currentPhotoId)) {
                        return;
                    }
                    slideshowStatus.setText("");
                    AlertDialog dialog = new AlertDialog.Builder(this)
                            .setTitle("Bildinformationen")
                            .setMessage("Die Bildinformationen konnten nicht geladen werden: "
                                    + e.getMessage())
                            .setPositiveButton("Schließen", null)
                            .create();
                    dialog.setOnDismissListener(ignored ->
                            resumeSlideshowAfterInformation(thisGeneration, photoId));
                    dialog.show();
                });
            }
        });
    }

    private String formatPhotoInformation(JSONObject asset) {
        JSONObject exif = asset.optJSONObject("exifInfo");
        String date = firstNonEmpty(
                exif == null ? null : exif.optString("dateTimeOriginal", null),
                asset.optString("localDateTime", null),
                asset.optString("fileCreatedAt", null));
        String location = formatPhotoLocation(exif);
        return "Aufgenommen: " + (date == null ? "Nicht verfügbar" : formatPhotoDate(date))
                + "\n\nOrt: " + location;
    }

    private String formatPhotoLocation(JSONObject exif) {
        if (exif == null) {
            return "Nicht verfügbar";
        }

        String place = joinNonEmpty(", ",
                exif.optString("city", null),
                exif.optString("state", null),
                exif.optString("country", null));
        double latitude = exif.optDouble("latitude", Double.NaN);
        double longitude = exif.optDouble("longitude", Double.NaN);
        boolean hasCoordinates = !Double.isNaN(latitude) && !Double.isInfinite(latitude)
                && !Double.isNaN(longitude) && !Double.isInfinite(longitude)
                && latitude >= -90 && latitude <= 90
                && longitude >= -180 && longitude <= 180;
        String coordinates = hasCoordinates
                ? String.format(Locale.getDefault(), "%.5f, %.5f", latitude, longitude)
                : null;
        if (place != null) {
            return coordinates == null ? place : place + " (" + coordinates + ")";
        }
        return coordinates == null ? "Nicht verfügbar" : coordinates;
    }

    private String formatPhotoDate(String value) {
        String parseValue = value;
        boolean utcSuffix = parseValue.endsWith("Z");
        boolean hasOffset = false;
        if (utcSuffix) {
            parseValue = parseValue.substring(0, parseValue.length() - 1);
        } else {
            Matcher offset = Pattern.compile("([+-]\\d{2}):?(\\d{2})$")
                    .matcher(parseValue);
            if (offset.find()) {
                parseValue = parseValue.substring(0, offset.start())
                        + offset.group(1) + offset.group(2);
                hasOffset = true;
            }
        }

        String[] patterns = {
                "yyyy-MM-dd'T'HH:mm:ss.SSS",
                "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy:MM:dd HH:mm:ss",
                "yyyy-MM-dd"
        };
        for (String basePattern : patterns) {
            String pattern = basePattern + (hasOffset ? "Z" : "");
            SimpleDateFormat parser = new SimpleDateFormat(pattern, Locale.US);
            parser.setLenient(false);
            if (utcSuffix) {
                parser.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            }
            ParsePosition position = new ParsePosition(0);
            Date parsed = parser.parse(parseValue, position);
            if (parsed != null && position.getIndex() == parseValue.length()) {
                return DateFormat.getDateTimeInstance(
                        DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault()).format(parsed);
            }
        }
        return value;
    }

    private String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty() && !"null".equals(value)) {
                return value;
            }
        }
        return null;
    }

    private String joinNonEmpty(String delimiter, String... values) {
        StringBuilder result = new StringBuilder();
        for (String value : values) {
            if (value != null && !value.trim().isEmpty() && !"null".equals(value)) {
                if (result.length() > 0) {
                    result.append(delimiter);
                }
                result.append(value.trim());
            }
        }
        return result.length() == 0 ? null : result.toString();
    }

    private void resumeSlideshowAfterInformation(int thisGeneration, String photoId) {
        if (isCurrent(thisGeneration) && photoId.equals(currentPhotoId)) {
            scheduleNextPhoto(thisGeneration);
        }
    }

    private void scheduleNextPhoto(int thisGeneration) {
        if (!isCurrent(thisGeneration)) {
            return;
        }
        int minutes = Integer.parseInt(preferences.getString("interval_minutes", "5"));
        handler.removeCallbacks(advanceRunnable);
        handler.postDelayed(advanceRunnable, minutes * 60L * 1000L);
    }

    private boolean isCurrent(int expectedGeneration) {
        return playing && generation == expectedGeneration && !isFinishing();
    }

    private List<Album> fetchAlbums(String server, String key) throws Exception {
        JSONArray response = requestArray(server, key, "/api/albums");
        List<Album> result = new ArrayList<>();
        for (int i = 0; i < response.length(); i++) {
            JSONObject item = response.getJSONObject(i);
            result.add(new Album(item.getString("id"), item.getString("albumName")));
        }
        return result;
    }

    private List<String> fetchPhotoBatch(String server, String key) throws Exception {
        List<String> result = new ArrayList<>();
        String source = preferences.getString("source", "all");
        JSONObject body = new JSONObject();
        body.put("size", PHOTO_BATCH_SIZE);
        JSONObject filter = new JSONObject();
        filter.put("type", new JSONObject().put("eq", "IMAGE"));
        if ("favorites".equals(source)) {
            filter.put("isFavorite", new JSONObject().put("eq", true));
        } else if ("album".equals(source)) {
            String albumId = preferences.getString("album_id", "");
            if (albumId.isEmpty()) {
                throw new IOException("Es ist kein Album ausgewählt.");
            }
            filter.put("albumIds", new JSONObject()
                    .put("any", new JSONArray().put(albumId)));
        } else if (!"all".equals(source)) {
            throw new IOException("Die gespeicherte Bildquelle ist unbekannt.");
        }
        body.put("filter", filter);

        JSONArray items = requestArray(server, key, "POST", "/api/search/random", body);
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            if ("IMAGE".equals(item.optString("type"))) {
                result.add(item.getString("id"));
            }
        }
        return result;
    }

    private Bitmap fetchThumbnail(String server, String key, String id) throws Exception {
        HttpURLConnection connection = openConnection(server,
                "/api/assets/" + id + "/thumbnail?size=preview", "GET", key);
        try {
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw httpError(connection, code);
            }
            try (InputStream input = connection.getInputStream()) {
                Bitmap bitmap = BitmapFactory.decodeStream(input);
                if (bitmap == null) {
                    throw new IOException("Immich hat ein ungültiges Bild geliefert.");
                }
                return bitmap;
            }
        } finally {
            connection.disconnect();
        }
    }

    private JSONArray requestArray(String server, String key, String path) throws Exception {
        return requestArray(server, key, "GET", path, null);
    }

    private JSONArray requestArray(String server, String key, String method,
                                  String path, JSONObject body) throws Exception {
        HttpURLConnection connection = openConnection(server, path, method, key);
        try {
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(data);
                }
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw httpError(connection, code);
            }
            return new JSONArray(readBody(connection.getInputStream()));
        } finally {
            connection.disconnect();
        }
    }

    private JSONObject requestObject(String server, String key, String method,
                                      String path, JSONObject body) throws Exception {
        HttpURLConnection connection = openConnection(server, path, method, key);
        try {
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(data);
                }
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw httpError(connection, code);
            }
            return new JSONObject(readBody(connection.getInputStream()));
        } finally {
            connection.disconnect();
        }
    }

    private HttpURLConnection openConnection(String server, String path,
                                              String method, String key) throws Exception {
        URL url = new URL(normalizeServer(server) + path);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (connection instanceof HttpsURLConnection) {
            ((HttpsURLConnection) connection)
                    .setSSLSocketFactory(ImmichTls.socketFactory(getApplicationContext()));
        }
        connection.setRequestMethod(method);
        connection.setConnectTimeout(REQUEST_TIMEOUT_MS);
        connection.setReadTimeout(REQUEST_TIMEOUT_MS);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("x-api-key", key);
        return connection;
    }

    private String readBody(InputStream input) throws IOException {
        try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private IOException httpError(HttpURLConnection connection, int code) throws IOException {
        String detail = "";
        InputStream error = connection.getErrorStream();
        if (error != null) {
            detail = readBody(error).replace('\n', ' ').trim();
            if (detail.length() > 240) {
                detail = detail.substring(0, 240);
            }
        }
        return new IOException("HTTP " + code + (detail.isEmpty() ? "" : ": " + detail));
    }

    private void showSettingsError(String message) {
        handler.post(() -> {
            if (settingsStatus != null && !isFinishing()) {
                settingsStatus.setText(message);
                settingsStatus.setTextColor(Color.RED);
            }
        });
    }

    private String normalizeServer(String value) {
        String server = value.trim();
        while (server.endsWith("/")) {
            server = server.substring(0, server.length() - 1);
        }
        return server;
    }

    private EditText editText(String value, int inputType) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(value);
        input.setInputType(inputType);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.GRAY);
        input.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                Color.rgb(128, 203, 196)));
        return input;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private Button button(String value) {
        Button button = new Button(this);
        button.setText(value);
        return button;
    }

    private LinearLayout.LayoutParams marginParams(int width, int height,
                                                   int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.setMargins(left, top, right, bottom);
        return params;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static final class Album {
        final String id;
        final String name;

        Album(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }
}
