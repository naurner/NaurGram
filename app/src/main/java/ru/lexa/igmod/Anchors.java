package ru.lexa.igmod;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.MethodDataList;

import java.util.Arrays;
import java.util.List;

/**
 * Resolves Instagram methods by anchors that survive obfuscation.
 *
 * Class and method names in Instagram are renamed on every release ({@code X.0aB}
 * and friends), but these do not change:
 *   - REST endpoint paths, because the server expects them verbatim;
 *   - JSON keys in API responses, for the same reason;
 *   - user-visible English strings.
 *
 * So we search by string constant and walk up from there.
 */
final class Anchors {

    private Anchors() {
    }

    /** One thing we want to find, described by the strings its method must contain. */
    static final class Anchor {
        final String id;
        final String purpose;
        final List<String> strings;

        Anchor(String id, String purpose, String... strings) {
            this.id = id;
            this.purpose = purpose;
            this.strings = Arrays.asList(strings);
        }
    }

    /**
     * Anchors for the first two features.
     *
     * Each entry is searched on its own: a method only has to contain the one
     * string, so a renamed or split-up method still turns up.
     */
    static final Anchor[] ANCHORS = new Anchor[]{

            // --- media download ---------------------------------------------
            // JSON keys that carry the media URLs we want to save.
            new Anchor("media.image", "image URL list in media model", "image_versions2"),
            new Anchor("media.video", "video URL list in media model", "video_versions"),
            new Anchor("media.candidates", "URL candidate list", "candidates"),
            // A menu we can hang a "Download" item next to.
            new Anchor("menu.copylink", "share sheet / media options menu", "copy_link"),
    };

    /**
     * Discovery pass: log every candidate for every anchor.
     *
     * Deliberately read-only. The output is meant to be cross-checked in jadx
     * (and confirmed live with Frida) before any of these get hooked.
     */
    static void report(DexKitBridge bridge) {
        ModuleEntry.Log.i("---- DexKit anchor discovery start ----");

        for (Anchor a : ANCHORS) {
            try {
                MethodDataList found = bridge.findMethod(
                        FindMethod.create().matcher(
                                MethodMatcher.create().usingStrings(a.strings)));

                ModuleEntry.Log.i("anchor " + a.id + " (" + a.purpose + ") strings="
                        + a.strings + " -> " + found.size() + " hit(s)");

                int shown = 0;
                for (MethodData m : found) {
                    if (shown++ >= 15) {
                        ModuleEntry.Log.i("    ... " + (found.size() - 15) + " more");
                        break;
                    }
                    ModuleEntry.Log.i("    " + m.getDescriptor());
                }
            } catch (Throwable t) {
                ModuleEntry.Log.e("anchor " + a.id + " query failed", t);
            }
        }

        ModuleEntry.Log.i("---- DexKit anchor discovery end ----");
    }
}
