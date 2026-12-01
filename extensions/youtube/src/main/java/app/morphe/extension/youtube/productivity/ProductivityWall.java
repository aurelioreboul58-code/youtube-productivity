/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.productivity;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/** Full-screen blocker shown whenever YouTube has no credited viewing time. */
final class ProductivityWall implements Application.ActivityLifecycleCallbacks {
    private static WeakReference<Activity> current = new WeakReference<>(null);
    private static FrameLayout wall;
    private static boolean lifecycleRegistered;

    private ProductivityWall() {
    }

    static void initialize(Activity activity) {
        current = new WeakReference<>(activity);
        if (!lifecycleRegistered) {
            lifecycleRegistered = true;
            activity.getApplication().registerActivityLifecycleCallbacks(new ProductivityWall());
        }
        activity.getWindow().getDecorView().post(ProductivityWall::refresh);
    }

    static void refresh() {
        final Activity activity = current.get();
        if (activity == null || activity.isFinishing()) return;
        activity.runOnUiThread(() -> {
            final ViewGroup root = activity.findViewById(android.R.id.content);
            if (root == null) return;
            if (wall == null || wall.getParent() != root) {
                wall = create(activity);
                root.addView(wall, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            wall.setVisibility(YouTubeProductivityPatch.hasRemainingQuota() ? View.GONE : View.VISIBLE);
        });
    }

    private static FrameLayout create(Activity activity) {
        final FrameLayout overlay = new FrameLayout(activity);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        overlay.setBackgroundColor(Color.rgb(18, 18, 18));

        final LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(activity, 28), dp(activity, 28), dp(activity, 28), dp(activity, 28));

        final TextView title = text(activity, "Temps de travail requis", 28, Color.WHITE);
        title.setGravity(Gravity.CENTER);
        content.addView(title, matchWidth());

        final TextView explanation = text(activity,
                "Éteins ton téléphone, travaille, puis importe le fichier periodes_eteintes.txt généré aujourd’hui par aShell.",
                17, Color.rgb(220, 220, 220));
        explanation.setGravity(Gravity.CENTER);
        final LinearLayout.LayoutParams explanationParams = matchWidth();
        explanationParams.topMargin = dp(activity, 18);
        content.addView(explanation, explanationParams);

        final TextView rule = text(activity,
                "1 h éteinte = 15 min • 2 h = 30 min • 3 h = 1 h • 4 h = 1 h 30\n"
                        + "Les périodes avant 12 h en semaine, ou avant 8 h le week-end, ne comptent pas.",
                14, Color.rgb(170, 170, 170));
        rule.setGravity(Gravity.CENTER);
        final LinearLayout.LayoutParams ruleParams = matchWidth();
        ruleParams.topMargin = dp(activity, 22);
        content.addView(rule, ruleParams);

        final Button importButton = new Button(activity);
        importButton.setAllCaps(false);
        importButton.setText("Importer periodes_eteintes.txt");
        importButton.setTextColor(Color.WHITE);
        final GradientDrawable buttonBackground = new GradientDrawable();
        buttonBackground.setColor(Color.rgb(189, 40, 40));
        buttonBackground.setCornerRadius(dp(activity, 12));
        importButton.setBackground(buttonBackground);
        importButton.setOnClickListener(view -> activity.startActivity(new Intent(activity, GateImportActivity.class)));
        final LinearLayout.LayoutParams buttonParams = matchWidth();
        buttonParams.topMargin = dp(activity, 28);
        content.addView(importButton, buttonParams);

        final FrameLayout.LayoutParams contentParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        overlay.addView(content, contentParams);
        return overlay;
    }

    private static TextView text(Activity activity, String value, int sizeSp, int color) {
        final TextView text = new TextView(activity);
        text.setText(value);
        text.setTextSize(sizeSp);
        text.setTextColor(color);
        return text;
    }

    private static LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    @Override public void onActivityResumed(Activity activity) {
        if (!(activity instanceof GateImportActivity)) {
            current = new WeakReference<>(activity);
            YouTubeProductivityPatch.appVisibilityChanged(true);
            refresh();
        }
    }

    @Override public void onActivityPaused(Activity activity) {
        if (!(activity instanceof GateImportActivity)) {
            YouTubeProductivityPatch.appVisibilityChanged(false);
        }
    }

    @Override public void onActivityCreated(Activity activity, android.os.Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, android.os.Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { }
}
