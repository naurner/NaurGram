package ru.lexa.naurgram.installer;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup.LayoutParams;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Arrays;

/** The only screen: how to install, a status line and one button for the next step. */
public class MainActivity extends Activity implements Job.Listener {
    private static final int PICK = 1, UNINSTALL = 2;
    private static final String COPY = "copy";

    private Job job;
    private TextView status, error, hint;
    private ProgressBar bar;
    private Button main, second;
    private View choice, copyCard, replaceCard;
    /** Install next to Instagram instead of replacing it; null until the user or the phone decides. */
    private Boolean copy;
    /** The user has asked to install, so continue as soon as the old app is gone. */
    private boolean installNext;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        job = Job.get(this);
        installNext = state != null && state.getBoolean("installNext");
        SharedPreferences p = getPreferences(MODE_PRIVATE);
        if (p.contains(COPY)) copy = p.getBoolean(COPY, true);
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
            job.patch(null, data.getData(), copy);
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
        Instagram original = Instagram.installed(this, Instagram.PACKAGE);
        Instagram separate = Instagram.installed(this, Instagram.COPY_PACKAGE);
        boolean canReplace = !original.system || original.kind == Instagram.Kind.NAURGRAM;
        if (copy == null) {
            // Whoever already has one of the variants keeps it.
            copy = original.kind != Instagram.Kind.NAURGRAM || separate.kind == Instagram.Kind.NAURGRAM;
        }
        if (!canReplace) copy = true;
        Instagram target = copy ? separate : original;
        Instagram source = source(target, original, separate);
        String want = Instagram.VERSIONS.get(0);

        bar.setVisibility(View.GONE);
        hint.setVisibility(View.GONE);
        error.setText(job.error);
        error.setVisibility(job.error == null ? View.GONE : View.VISIBLE);
        button(main, null, null);
        button(second, null, null);

        boolean arm64 = Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a");
        choice.setVisibility(arm64 ? View.VISIBLE : View.GONE);
        select(copyCard, copy);
        select(replaceCard, !copy);
        replaceCard.setEnabled(canReplace);
        replaceCard.setAlpha(canReplace ? 1 : 0.45f);

        if (!arm64) {
            status.setText(R.string.s_cpu);
        } else if (job.isReady(copy)) {
            boolean remove = target.kind == Instagram.Kind.ORIGINAL || target.kind == Instagram.Kind.FOREIGN;
            // Android's own dialog about this is easy to dismiss, and it does not report that back.
            boolean allowed = getPackageManager().canRequestPackageInstalls();
            if (!remove && allowed && installNext && job.error == null) {
                installNext = false;
                job.install(copy);
                return;
            }
            if (remove) status.setText(copy ? R.string.s_uninstall_copy : R.string.s_uninstall);
            else status.setText(allowed ? R.string.s_install : R.string.s_allow);
            if (remove) {
                button(main, getString(copy ? R.string.b_uninstall_copy : R.string.b_uninstall),
                        () -> uninstall(target.packageName));
            } else if (!allowed) {
                button(main, getString(R.string.b_allow), this::allowInstalls);
            } else {
                button(main, getString(R.string.b_confirm), () -> job.install(copy));
            }
            button(second, getString(R.string.b_reset), () -> {
                job.reset();
                refresh();
            });
        } else if (target.kind == Instagram.Kind.NAURGRAM && target.current) {
            status.setText(getString(copy ? R.string.s_done_copy : R.string.s_done, BuildConfig.VERSION_NAME));
            button(main, getString(R.string.b_open), () -> open(target.packageName));
        } else if (source != null) {
            boolean update = target.kind == Instagram.Kind.NAURGRAM;
            status.setText(update ? getString(R.string.s_update, BuildConfig.VERSION_NAME)
                    : getString(R.string.s_found, source.version));
            button(main, getString(update ? R.string.b_update : R.string.b_install), () -> patch(source));
            button(second, getString(R.string.b_pick), this::pick);
        } else {
            status.setText(original.kind == Instagram.Kind.FOREIGN ? getString(R.string.s_foreign, want)
                    : original.kind == Instagram.Kind.NONE || original.supported() ? getString(R.string.s_none, want)
                    : getString(R.string.s_other, original.version, want));
            button(main, getString(R.string.b_download, want), () -> download(want));
            button(second, getString(R.string.b_pick), this::pick);
        }
    }

    /** The newest installed app to take Instagram from; Android does not allow going back to an older version. */
    private static Instagram source(Instagram target, Instagram... installed) {
        Instagram best = null;
        for (Instagram i : installed) {
            if (!i.usable() || target.kind == Instagram.Kind.NAURGRAM && i.versionCode < target.versionCode) continue;
            if (best == null || i.versionCode > best.versionCode) best = i;
        }
        return best;
    }

    private void choose(boolean value) {
        if (copy == value) return;
        copy = value;
        job.error = null;
        installNext = false;
        getPreferences(MODE_PRIVATE).edit().putBoolean(COPY, value).apply();
        refresh();
    }

    private void showProgress() {
        int text = job.step == Job.Step.COPY ? R.string.p_copy
                : job.step == Job.Step.VERIFY ? R.string.p_verify
                : job.step == Job.Step.PATCH ? R.string.p_patch : R.string.p_install;
        choice.setVisibility(View.GONE);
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
        job.patch(ig, null, copy);
    }

    private void uninstall(String packageName) {
        installNext = true;
        job.error = null;
        startActivityForResult(new Intent(Intent.ACTION_DELETE,
                Uri.fromParts("package", packageName, null)), UNINSTALL);
    }

    /** Installation goes on when the user comes back with the switch turned on. */
    private void allowInstalls() {
        installNext = true;
        job.error = null;
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException e) {
            // No such screen on this phone: let the system ask in its own way.
            job.install(copy);
        }
    }

    private void open(String packageName) {
        Intent i = getPackageManager().getLaunchIntentForPackage(packageName);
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
        box.setPadding(dp(24), dp(32), dp(24), dp(24));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(logo, new LinearLayout.LayoutParams(dp(72), dp(72)));

        TextView title = text(28, R.color.text);
        title.setText(R.string.title);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        add(box, title, 8);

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

        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.VERTICAL);
        TextView question = text(15, R.color.muted);
        question.setText(R.string.c_question);
        cards.addView(question);
        copyCard = card(R.string.c_copy, R.string.c_copy_text, () -> choose(true));
        add(cards, copyCard, 10);
        replaceCard = card(R.string.c_replace, R.string.c_replace_text, () -> choose(false));
        add(cards, replaceCard, 10);
        choice = cards;
        add(box, choice, 24);

        main = button(true);
        add(box, main, 24);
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

    /** One way to install: a radio button, a name and what it means. */
    private View card(int title, int text, Runnable action) {
        LinearLayout card = new LinearLayout(this);
        card.setPadding(dp(8), dp(14), dp(16), dp(14));
        RadioButton radio = new RadioButton(this);
        radio.setId(android.R.id.checkbox);
        radio.setClickable(false);
        radio.setFocusable(false);
        radio.setButtonTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        card.addView(radio, new LinearLayout.LayoutParams(dp(40), dp(24)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(16, R.color.text);
        name.setText(title);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setGravity(Gravity.START);
        texts.addView(name);
        TextView about = text(14, R.color.muted);
        about.setText(text);
        about.setGravity(Gravity.START);
        about.setPadding(0, dp(4), 0, 0);
        texts.addView(about);
        card.addView(texts, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        card.setOnClickListener(v -> action.run());
        return card;
    }

    private void select(View card, boolean selected) {
        ((RadioButton) card.findViewById(android.R.id.checkbox)).setChecked(selected);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(14));
        shape.setColor(getColor(R.color.card));
        if (selected) shape.setStroke(dp(2), getColor(R.color.accent));
        card.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), shape, null));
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
