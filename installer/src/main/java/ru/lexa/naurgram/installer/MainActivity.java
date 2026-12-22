package ru.lexa.naurgram.installer;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup.LayoutParams;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Arrays;

/** The only screen: one status line and one button for the next step. */
public class MainActivity extends Activity implements Job.Listener {
    private static final int PICK = 1, UNINSTALL = 2;

    private Job job;
    private TextView status, error, hint;
    private ProgressBar bar;
    private Button main, second;
    /** The user has asked to install, so continue as soon as the old app is gone. */
    private boolean installNext;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        job = Job.get(this);
        installNext = state != null && state.getBoolean("installNext");
        setContentView(build());
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("installNext", installNext);
    }

    @Override
    protected void onResume() {
        super.onResume();
        job.listener = this;
        refresh();
    }

    @Override
    protected void onDestroy() {
        if (job.listener == this) job.listener = null;
        super.onDestroy();
    }

    @Override
    public void onJobChanged() {
        refresh();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == PICK && result == RESULT_OK && data != null && data.getData() != null) {
            installNext = true;
            job.patch(null, data.getData());
        }
    }

    // ---- state

    private void refresh() {
        if (job.running()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            showProgress();
            return;
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Instagram ig = Instagram.installed(this);
        String want = Instagram.VERSIONS.get(0);

        bar.setVisibility(View.GONE);
        hint.setVisibility(View.GONE);
        error.setText(job.error);
        error.setVisibility(job.error == null ? View.GONE : View.VISIBLE);
        button(main, null, null);
        button(second, null, null);

        if (!Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")) {
            status.setText(R.string.s_cpu);
        } else if (ig.system && ig.kind != Instagram.Kind.NAURGRAM) {
            status.setText(R.string.s_system);
        } else if (job.isReady()) {
            boolean replace = ig.kind == Instagram.Kind.ORIGINAL || ig.kind == Instagram.Kind.FOREIGN;
            if (!replace && installNext && job.error == null) {
                installNext = false;
                job.install();
                return;
            }
            status.setText(replace ? R.string.s_uninstall : R.string.s_install);
            if (replace) button(main, getString(R.string.b_uninstall), this::uninstall);
            else button(main, getString(R.string.b_confirm), job::install);
            button(second, getString(R.string.b_reset), () -> {
                job.reset();
                refresh();
            });
        } else if (ig.kind == Instagram.Kind.NAURGRAM && ig.current) {
            status.setText(getString(R.string.s_done, BuildConfig.VERSION_NAME));
            button(main, getString(R.string.b_open), this::openInstagram);
        } else if (ig.kind == Instagram.Kind.NAURGRAM && ig.supported()) {
            status.setText(getString(R.string.s_update, BuildConfig.VERSION_NAME));
            button(main, getString(R.string.b_update), () -> patch(ig));
            button(second, getString(R.string.b_pick), this::pick);
        } else if (ig.kind == Instagram.Kind.ORIGINAL && ig.supported()) {
            status.setText(getString(R.string.s_found, ig.version));
            button(main, getString(R.string.b_install), () -> patch(ig));
            button(second, getString(R.string.b_pick), this::pick);
        } else {
            status.setText(ig.kind == Instagram.Kind.NONE ? getString(R.string.s_none, want)
                    : ig.kind == Instagram.Kind.FOREIGN ? getString(R.string.s_foreign, want)
                    : getString(R.string.s_other, ig.version, want));
            button(main, getString(R.string.b_download, want), () -> download(want));
            button(second, getString(R.string.b_pick), this::pick);
        }
    }

    private void showProgress() {
        int text = job.step == Job.Step.COPY ? R.string.p_copy
                : job.step == Job.Step.VERIFY ? R.string.p_verify
                : job.step == Job.Step.PATCH ? R.string.p_patch : R.string.p_install;
        status.setText(text);
        error.setVisibility(View.GONE);
        bar.setVisibility(View.VISIBLE);
        bar.setIndeterminate(job.percent < 0);
        if (job.percent >= 0) bar.setProgress(job.percent);
        hint.setText(R.string.keep_open);
        hint.setVisibility(View.VISIBLE);
        button(main, null, null);
        button(second, null, null);
        if (job.waitingForUser()) {
            status.setText(R.string.s_install);
            hint.setVisibility(View.GONE);
            button(second, getString(R.string.b_again), job::askAgain);
        }
    }

    private void patch(Instagram ig) {
        installNext = true;
        job.patch(ig, null);
    }

    private void uninstall() {
        installNext = true;
        job.error = null;
        startActivityForResult(new Intent(Intent.ACTION_DELETE,
                Uri.fromParts("package", Instagram.PACKAGE, null)), UNINSTALL);
    }

    private void openInstagram() {
        Intent i = getPackageManager().getLaunchIntentForPackage(Instagram.PACKAGE);
        if (i != null) startActivity(i);
    }

    private void download(String version) {
        String url = "https://www.apkmirror.com/?post_type=app_release&searchtype=app&s=instagram+" + version;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            job.error = getString(R.string.e_no_browser, url);
            refresh();
        }
    }

    private void pick() {
        // Bundles have no MIME type of their own, so any file can be chosen and is checked later.
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents", "primary:Download")), PICK);
    }

    // ---- views

    private View build() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(24), dp(56), dp(24), dp(24));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(logo, new LinearLayout.LayoutParams(dp(96), dp(96)));

        TextView title = text(28, R.color.text);
        title.setText(R.string.title);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        add(box, title, 16);

        status = text(17, R.color.text);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(box, status, 12);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        bar.setIndeterminateTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        add(box, bar, 24);

        hint = text(14, R.color.muted);
        add(box, hint, 8);

        error = text(15, R.color.error);
        add(box, error, 16);

        main = button(true);
        add(box, main, 32);
        second = button(false);
        add(box, second, 8);

        TextView warning = text(13, R.color.muted);
        warning.setText(R.string.warning);
        add(box, warning, 32);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(box);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        return scroll;
    }

    private void add(LinearLayout box, View v, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(top);
        box.addView(v, p);
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(getColor(color));
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private Button button(boolean primary) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(52));
        b.setTextColor(getColor(primary ? android.R.color.white : R.color.accent));
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(14));
        shape.setColor(getColor(primary ? R.color.accent : R.color.card));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), shape, null));
        return b;
    }

    private static void button(Button b, String label, Runnable action) {
        b.setVisibility(label == null ? View.GONE : View.VISIBLE);
        b.setText(label);
        b.setOnClickListener(action == null ? null : v -> action.run());
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
