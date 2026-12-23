/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.productivity;

import android.app.Activity;
import android.app.Application;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

import app.morphe.extension.youtube.ambientlight.LightSurface;
import app.morphe.extension.youtube.shared.PlayerType;

/** Applies gradual desaturation, audio-only video veil, and dismissible inter-video countdowns. */
final class ProductivityUi implements Application.ActivityLifecycleCallbacks {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static WeakReference<Activity> current = new WeakReference<>(null);
    private static volatile boolean resumed;
    private static boolean initialized;
    private static volatile int saturationPercent = 100;
    private static volatile int delayRemainingSeconds;
    private static volatile boolean audioOnlyMode;
    private static int appliedSaturation = -1;
    private static WeakReference<View> appliedDecor = new WeakReference<>(null);
    private static WeakReference<FrameLayout> delayOverlay = new WeakReference<>(null);
    private static WeakReference<TextView> delayLabel = new WeakReference<>(null);
    private static WeakReference<FrameLayout> audioVeil = new WeakReference<>(null);

    private ProductivityUi() {
    }

    static void initialize(Activity activity) {
        if (activity == null) return;
        current = new WeakReference<>(activity);
        if (!initialized) {
            initialized = true;
            activity.getApplication().registerActivityLifecycleCallbacks(new ProductivityUi());
            PlayerType.getOnChange().addObserver(type -> refresh());
        }
        // Do not touch the window or DecorView here: initialize() runs at index 0 of
        // MainActivity.onCreate(), before AppCompat requests window features.
    }

    static void update(float saturation, int delaySeconds, boolean audioOnly) {
        saturationPercent = Math.max(0, Math.min(100, Math.round(saturation * 100f)));
        delayRemainingSeconds = Math.max(0, delaySeconds);
        audioOnlyMode = audioOnly;
        refresh();
    }

    static void refresh() {
        if (!resumed) return;
        final Activity activity = current.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        main.post(() -> {
            if (!resumed || current.get() != activity) return;
            applyTo(activity);
        });
    }

    private static void applyTo(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        applyDesaturation(activity);
        applyDelayOverlay(activity);
        applyAudioVeil(activity);
    }

    private static void applyDesaturation(Activity activity) {
        final View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        if (decor == null) return;
        final int target = YouTubeProductivityPatch.isGuardActive() ? saturationPercent : 100;
        if (appliedDecor.get() == decor && appliedSaturation == target) return;
        appliedDecor = new WeakReference<>(decor);
        appliedSaturation = target;
        if (target >= 100) {
            decor.setLayerType(View.LAYER_TYPE_NONE, null);
            return;
        }
        final ColorMatrix matrix = new ColorMatrix();
        matrix.setSaturation(target / 100f);
        final Paint paint = new Paint();
        paint.setColorFilter(new ColorMatrixColorFilter(matrix));
        decor.setLayerType(View.LAYER_TYPE_HARDWARE, paint);
    }

    private static void applyDelayOverlay(Activity activity) {
        final ViewGroup root = activity.findViewById(android.R.id.content);
        if (root == null) return;
        final int remaining = YouTubeProductivityPatch.isGuardActive() ? delayRemainingSeconds : 0;
        FrameLayout overlay = delayOverlay.get();
        if (remaining <= 0) {
            if (overlay != null) overlay.setVisibility(View.GONE);
            return;
        }
        if (overlay == null || overlay.getParent() != root) {
            overlay = createDelayOverlay(activity);
            delayOverlay = new WeakReference<>(overlay);
            root.addView(overlay, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        final TextView label = delayLabel.get();
        if (label != null) label.setText("Ouverture de la vidéo dans " + remaining + " s");
        overlay.setVisibility(View.VISIBLE);
    }

    private static FrameLayout createDelayOverlay(Activity activity) {
        final FrameLayout backdrop = new FrameLayout(activity);
        backdrop.setBackgroundColor(Color.argb(215, 18, 18, 22));
        backdrop.setClickable(true);
        backdrop.setFocusable(true);

        final LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        final int pad = dp(activity, 24);
        card.setPadding(pad, pad, pad, pad);
        final GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.rgb(32, 32, 36));
        cardBg.setCornerRadius(dp(activity, 16));
        card.setBackground(cardBg);

        final TextView countdown = new TextView(activity);
        countdown.setTextColor(Color.WHITE);
        countdown.setTextSize(20);
        countdown.setGravity(Gravity.CENTER);
        delayLabel = new WeakReference<>(countdown);
        card.addView(countdown);

        final TextView hint = new TextView(activity);
        hint.setText("Prends une seconde avant de lancer cette vidéo.");
        hint.setTextColor(Color.rgb(190, 190, 196));
        hint.setTextSize(14);
        hint.setGravity(Gravity.CENTER);
        final LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintParams.topMargin = dp(activity, 10);
        card.addView(hint, hintParams);

        final Button close = new Button(activity);
        close.setAllCaps(false);
        close.setText("Fermer et naviguer");
        close.setTextColor(Color.WHITE);
        final GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(Color.rgb(80, 80, 88));
        btnBg.setCornerRadius(dp(activity, 10));
        close.setBackground(btnBg);
        close.setOnClickListener(view -> YouTubeProductivityPatch.cancelDelay());
        final LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnParams.topMargin = dp(activity, 18);
        card.addView(close, btnParams);

        final FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        final int margin = dp(activity, 24);
        cardParams.setMargins(margin, margin, margin, margin);
        backdrop.addView(card, cardParams);
        return backdrop;
    }

    private static void applyAudioVeil(Activity activity) {
        FrameLayout veil = audioVeil.get();
        final boolean show = YouTubeProductivityPatch.isGuardActive()
                && audioOnlyMode
                && !PlayerType.getCurrent().isNoneOrHidden();
        if (!show) {
            if (veil != null && veil.getParent() instanceof ViewGroup parent) parent.removeView(veil);
            audioVeil.clear();
            return;
        }
        final ViewGroup root = activity.findViewById(android.R.id.content);
        final View surface = root == null ? null : findLargestSurface(root, null);
        if (surface == null || !(surface.getParent() instanceof ViewGroup parent)) return;
        if (veil == null || veil.getParent() != parent) {
            if (veil != null && veil.getParent() instanceof ViewGroup old) old.removeView(veil);
            veil = createAudioVeil(activity);
            audioVeil = new WeakReference<>(veil);
            final int index = Math.min(parent.getChildCount(), parent.indexOfChild(surface) + 1);
            parent.addView(veil, index, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        veil.setVisibility(View.VISIBLE);
    }

    private static FrameLayout createAudioVeil(Activity activity) {
        final FrameLayout veil = new FrameLayout(activity);
        veil.setBackgroundColor(Color.rgb(16, 16, 18));
        veil.setClickable(false);
        veil.setFocusable(false);

        final LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        final int pad = dp(activity, 16);
        content.setPadding(pad, pad, pad, pad);

        final TextView title = new TextView(activity);
        title.setText("Mode Audio uniquement");
        title.setTextColor(Color.rgb(225, 225, 230));
        title.setTextSize(17);
        title.setGravity(Gravity.CENTER);
        content.addView(title);

        final TextView sub = new TextView(activity);
        sub.setText("Son actif • Verrouille l'écran pour écouter en fond");
        sub.setTextColor(Color.rgb(155, 155, 165));
        sub.setTextSize(13);
        sub.setGravity(Gravity.CENTER);
        final LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subParams.topMargin = dp(activity, 6);
        content.addView(sub, subParams);

        veil.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        return veil;
    }

    private static View findLargestSurface(View view, View best) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0f) return best;
        if ((view instanceof SurfaceView && !(view instanceof LightSurface)) || view instanceof TextureView) {
            final long area = (long) view.getWidth() * view.getHeight();
            if (area > 0 && (best == null || area > (long) best.getWidth() * best.getHeight())) {
                best = view;
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                best = findLargestSurface(group.getChildAt(i), best);
            }
        }
        return best;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    @Override
    public void onActivityResumed(Activity activity) {
        current = new WeakReference<>(activity);
        resumed = true;
        YouTubeProductivityPatch.appVisibilityChanged(true);
        applyTo(activity);
    }

    @Override
    public void onActivityPaused(Activity activity) {
        if (current.get() == activity) {
            resumed = false;
            YouTubeProductivityPatch.appVisibilityChanged(false);
        }
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override
    public void onActivityDestroyed(Activity activity) {
        if (current.get() == activity) {
            resumed = false;
            current.clear();
            delayOverlay.clear();
            delayLabel.clear();
            audioVeil.clear();
        }
    }
}
